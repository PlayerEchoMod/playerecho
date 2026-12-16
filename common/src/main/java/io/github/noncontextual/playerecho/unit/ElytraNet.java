package io.github.noncontextual.playerecho.unit;

import io.github.noncontextual.playerecho.brain.core.SwitchRegistry;
import io.github.noncontextual.playerecho.brain.mech.StandingSite;
import io.github.noncontextual.playerecho.input.BotInput;
import io.github.noncontextual.playerecho.input.InventoryInput;
import io.github.noncontextual.playerecho.input.InputSession;
import io.github.noncontextual.playerecho.brain.core.ModLog;
import io.github.noncontextual.playerecho.brain.mt.WorldScope;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.NetFlightSafety;
import io.github.noncontextual.playerecho.brain.core.NetLandingHint;
import io.github.noncontextual.playerecho.brain.core.NetPilot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.skill.mace.DiveTransfer;
import io.github.noncontextual.playerecho.brain.skill.mace.MaceDive;
import io.github.noncontextual.playerecho.brain.skill.mace.AirRecovery;
import io.github.noncontextual.playerecho.brain.skill.mace.EngageSlot;
import io.github.noncontextual.playerecho.brain.mech.MaceProbe;
import io.github.noncontextual.playerecho.brain.mech.VoidZones;
import io.github.noncontextual.playerecho.brain.perception.ColumnProbe;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import io.github.noncontextual.playerecho.brain.mech.ItemCaps;

/**
 * 带锤指挥官的鞘翅兜底反射（design/end_campaign.md §2.9，作者线：有鞘翅 + 烟花就不掉进虚空）：输入层（BotInput.head 开头）每 tick 看一次，
 * 和大脑的救援决策无关（旧代码 AirRecovery 在虚空上方判"摔不疼"、锤技能空中段 busy 时不动作，§2.9）。带锤、带鞘翅（能用）和烟花的兵，人在空中（上升中也算）、
 * 不在滑翔、脚下到虚空底部（或 FATAL_DROP 格内）没有能落的方块、不在砸龙的那几 tick 时，等反应 tick 后接管这名兵的按键：
 * 鞘翅不在身上就开背包换上（点鞘翅 → 点胸甲槽 → 点回原格，一 tick 一下），空格边沿展开，展开时定一个落点（NetLandingSites：首领台面上一格空的、
 * 自己的起飞点 / 走过的路、下面的地面），按 NetPilot 一段一段飞过去（头顶有遮挡先平着飞出去、斜着拉升、巡航、按滑翔推演进场，对不上就直飞复飞；
 * design/elytra_net_pilot.md），落地后换回胸甲。滑翔断了（空中再挨打）当 tick 重展开；龙在 DRAGON_NEAR 格内先背龙拉开再绕回。档位只影响反应（REACT），不影响救不救。
 * 每次触发记一行（ENTRIES + 日志）
 */
public final class ElytraNet {
    /** GameTest 改前 / 改后对照用；env ELYTRA_NET_OFF=1 也关 */
    public static volatile boolean ENABLED = System.getenv("ELYTRA_NET_OFF") == null;
    /** 反应（tick，按 tier.glide 档 0–3）：这批固定值，真实化（§2.5）从这里接；档 3 加换装 4 tick 合计 ≤ 5 之内展开不了时以 ≤ 5 + 换装为准 */
    static final int[] REACT = {8, 5, 3, 1};
    /**
     * 大脑自己在滑翔时只在真危险时接管（AI 助手 11-02：飞远本身不算，末地里大脑的远程鞘翅追击本来就飞得远）：脚下是虚空、已经低于落脚点、在往下掉，
     * 且连续这么多 tick（按 tier.glide 档 0–3）没有烟花在推
     */
    static final int[] GLIDE_SINK = {40, 33, 27, 20};
    /** 脚下这么多格内没有能落的方块算"落差致死" */
    static final int FATAL_DROP = 40;
    /** 往下看多深（格，§2.9 原文 64） */
    static final int LOOK_DOWN = 64;
    /** 龙在这么近内先背龙拉开（格）；拉开到这么远或拉了这么久再绕回 */
    static final double DRAGON_NEAR = 24, DRAGON_CLEAR = 32;
    static final int EVADE_MAX = 60;
    /**
     * 守候（等大脑接手衔接俯冲）一次兜底最多这么多 tick（不重新上弦）：守候是绕着提示飞的，32 格外 1 格 / tick 大约 1.8° / tick，160 tick 不到一圈
     * （驾驶的累计转角也管着它：spent）；到了就交给驾驶去落地
     */
    static final int STANDOFF_MAX = 160;
    /** 两发烟花之间至少隔（tick） */
    static final int ROCKET_GAP = 12;
    /** 一发烟花都没有时的滑翔俯仰（度，低头）：抬头会失速垂直掉，低头至少还往落脚点滑 */
    static final double NO_ROCKET_PITCH = 8;
    /** 换装两下之间隔（tick） */
    static final int CLICK_GAP = 1;
    /** 落地后换回胸甲：一步卡这么久就放手 */
    static final int BACK_GIVEUP = 40;
    /**
     * 预测撞上落点那一层（同一顶面高度）、离落点水平这么近算落地（格）：推演着地有 1–3 格的散布，只认落点那一格就会在台面上拉起来再飞一圈
     * （录像 13_42 的 Gloam；末地 5 × 5 的小平台上同样，AC-END-4 指挥官 300 tick 落不下来）
     */
    static final double LAND_R = 5;
    /** 预测连着撞这么多 tick（不在 CLEAR 里）就当头顶 / 前面有遮挡，让驾驶定一个出去的方向 */
    static final int OBSTRUCTED = 10;
    /** fallback 里预测碰到任何能站的顶面也算落地，但竖直速度不能比这个还快 */
    static final double ANY_LAND_VY = -0.8;
    /** 提示（首领）离定下的台面落点这么远就重新定（格） */
    static final double MOVED = 10;

    enum Step { IDLE, REACT, OPEN, CLICK1, CLICK2, CLICK3, DEPLOY, FLY, BACK_OPEN, BACK1, BACK2, BACK3 }

    public record Entry(String unit, int tier, long trigger, long deployed, int rockets, String target, String result, long end) {}

    public static final List<Entry> ENTRIES = new ArrayList<>();
    private static final Map<UUID, Long> CHAINS = new HashMap<>();
    /** 第 5 条开关（env ELYTRA_NET_NOCHAIN=1 关）；展开后稳住多久才考虑（tick）；烟花至少留一次自救的量；龙在水平多远内 */
    public static volatile boolean CHAIN = System.getenv("ELYTRA_NET_NOCHAIN") == null;
    static final int CHAIN_SETTLE = 10, CHAIN_ROCKETS = 4;
    static final double CHAIN_RANGE = 48;

    /** 鞘翅不在快捷栏、只能开背包换的次数（§2.9：kit 规定鞘翅常驻快捷栏，做不到时记） */
    public static int hotbarMiss;

    static final Map<UUID, ElytraNet> STATE = new HashMap<>();

    Step step = Step.IDLE;
    private long trigger, deployed = -1, stepAt, lastRocket = Long.MIN_VALUE / 2, evadeFrom = -1, landedAt;
    private UUID evadeDragon;
    private String evadeWorld;
    private Vec3 evadeKnown;
    private int tier, elytraSlot = -1, rocketsAtStart, react, glideSink;
    private boolean equipped, jumpLast, missLogged, refill, lastGliding;
    /**
     * 这一段已在空中提前换回胸甲（DiveCut，作者 11-15「我看他不提前换甲」）：滑翔断了是自己换的，不重展开，等落地。
     */
    private boolean cut;
    /** 诊断（11-17 DIVE_LEAD 对账，debug 时打）：换甲那一 tick 的推演落点（LEAD 0 / LEAD 2 / cut 自己的）、落点、换甲 tick */
    private double[] cutP0, cutP2, cutPc;
    private Vec3 cutGoal;
    private long cutTick;
    /** 不掉血的落差（同 FollowLift.SAFE_DROP） */
    static final double CUT_SAFE_DROP = 3.0;
    private int lastHotbarRocket = -1, lastRockets;
    /** 定下来的落点（target 是它的脚底中心，日志 / 记录用） */
    private NetLandingSites.Site site;
    private net.minecraft.world.phys.Vec3 target;
    private long siteAt = Long.MIN_VALUE / 2;
    private int collisionSamples, blockedTicks;
    NetPilot pilot;
    private NetPilot.Sky sky;
    private boolean fallbackCommitted;
    /** 这一次兜底拉升到落点那一层上面以后重新看过一次落点（作者「好歹斜着拉升拉起来再找降落点」） */
    private boolean looked;
    private final java.util.Set<BlockPos> failed = new java.util.HashSet<>();
    private Object landingTask;
    private String landingWorld;
    private Vec3 landingHint;
    /** 龙在场、看得见时的守候高度（这一次兜底定一次）；这一次兜底已经守了多少 tick（不清零） */
    private double standoffY = Double.NaN;
    private int standoffTicks;
    private boolean landingHeightKnown;
    public @FunctionalInterface
    interface PreparedOpening {
        boolean accepts(BotUnit unit, ServerPlayer player, long tick);
    }

    private PreparedOpening rebound;
    private DiveTransfer pendingDive;
    private record RecoveryYield(AirRecovery controller,Object lease,String life,String world) {}
    private RecoveryYield recoveryYield;
    private record EngageRecoveryYield(EngageSlot controller,Object lease,String life,String world) {}
    private EngageRecoveryYield engageRecoveryYield;
    private long steeredAt=Long.MIN_VALUE;
    private String targetWhy = "-", dangerWhy = "-";

    private ElytraNet() {}

    public static void remove(UUID id){
        NetLandingSites.release(id);
        var net=STATE.remove(id);if(net==null)return;
        net.forgetRecoveryYield();
        if(net.pendingDive!=null){
            var offer=net.pendingDive;net.pendingDive=null;offer.cancel();
            var pack=MacePack.LIVE.get(id);if(pack!=null)pack.slot.rejectNet(offer);
        }
    }

    public static void clear() {
        for(var net:STATE.values())net.forgetRecoveryYield();
        for(var entry:STATE.entrySet())if(entry.getValue().pendingDive!=null){
            var offer=entry.getValue().pendingDive;offer.cancel();var pack=MacePack.LIVE.get(entry.getKey());
            if(pack!=null)pack.slot.rejectNet(offer);
        }
        STATE.clear();
        CHAINS.clear();
        NetLandingSites.clear();
    }

    /** A successful cross-world call replaces the old-world rescue destination, but not its native item transaction. */
    public static void rebindPrepared(ServerPlayer p,PreparedOpening opening) {
        var net=STATE.get(p.getUUID());
        if(net==null || net.step==Step.IDLE || opening==null)return;
        net.cancelDive(p);net.forgetRecoveryYield();
        NetLandingSites.release(p.getUUID());
        net.rebound=opening;net.site=null;net.target=null;net.pilot=null;net.failed.clear();net.targetWhy="new-world preflight";
        net.glideSink=0;net.evadeFrom=-1;net.evadeDragon=null;net.evadeWorld=null;net.evadeKnown=null;
        var input=BotInput.of(p);input.awaitFlightResume=true;input.flightResumeWrittenAt=Long.MIN_VALUE;
    }

    public enum Rebind { RESCUE, TRANSACTION, WAIT_PILOT, RESUME }
    public static Rebind rebindDecision(boolean valid,boolean transaction,long grantAge) {
        return !valid?Rebind.RESCUE:transaction?Rebind.TRANSACTION:grantAge>=0&&grantAge<=1?Rebind.RESUME:Rebind.WAIT_PILOT;
    }

    private boolean reboundPilot(ServerPlayer p,BotInput in,long now) {
        if(rebound==null)return false;
        var unit=BotUnit.directory.player(p);
        boolean valid=unit!=null && rebound.accepts(unit,p,now) && p.hurtTime==0;
        long age=in.flightResumeWrittenAt==Long.MIN_VALUE?Long.MAX_VALUE:now-in.flightResumeWrittenAt;
        Rebind next=rebindDecision(valid,InventoryInput.inventoryBusy(p),age);
        if(next==Rebind.TRANSACTION)return false;
        if(next==Rebind.RESUME){
            finishRecoveryYield(p,true);
            end(p,"handed to authorized new-world pilot",now);step=Step.IDLE;
            rebound=null;in.awaitFlightResume=false;in.flightResumeWrittenAt=Long.MIN_VALUE;
            return true;
        }
        if(next==Rebind.WAIT_PILOT)return true;
        rebound=null;in.awaitFlightResume=false;in.flightResumeWrittenAt=Long.MIN_VALUE;
        commitSite(p,now,"new-world safety");
        return false;
    }

    /** 测量用：这名兵此刻被反射接管着 */
    public static boolean active(ServerPlayer p) {
        ElytraNet n = STATE.get(p.getUUID());
        return n != null && n.step != Step.IDLE;
    }

    public record GoAroundTrace(NetPilot.GoAroundObservation decision, NetLandingSites.Site siteAtDecision,
                         NetFlightSafety.Forecast firstSteeringForecast) {}
    GoAroundTrace pendingTrace;

    /** 测量用：这名兵此刻的反射状态（死时 EndTrial 打一行） */
    public static String describe(ServerPlayer p) {
        ElytraNet n = STATE.get(p.getUUID());
        if (n == null) return "-";
        return String.format(Locale.ROOT, "step %s trigger t=%d deployed %d target %s %s pilot %s go %d turned %.0f fallback %b home %d hint %s danger %s rockets (last tick) hotbar slot %d count %d gliding %b", n.step, n.trigger, n.deployed,
                n.targetWhy, n.target == null ? "-" : fmt(n.target), n.pilot == null ? "-" : n.pilot.phase(), n.pilot == null ? 0 : n.pilot.goArounds(), n.pilot == null ? 0 : n.pilot.turned(),
                n.pilot != null && n.pilot.fallback(), n.pilot == null ? 0 : n.pilot.home(), n.landingHint, n.dangerWhy, n.lastHotbarRocket, n.lastRockets, n.lastGliding);
    }

    /** BotInput.head 开头调：返回 true = 这一 tick 的按键归反射（已写进 in） */
    public static boolean tick(ServerPlayer p, BotInput in) {
        // 原地待命的旁观者在高空，不能把这段位置当成出场后的坠落。
        if (p.isSpectator()) {
            if (active(p)) remove(p.getUUID());
            return false;
        }
        ElytraNet n = STATE.computeIfAbsent(p.getUUID(), k -> new ElytraNet());
        try {
            return n.run(p, in);
        } catch (RuntimeException e) {
            ModLog.LOG.error("[elytranet] {} failed", p.getName().getString(), e);
            n.cancelDive(p);n.finishRecoveryYield(p,false);
            n.step = Step.IDLE;
            return false;
        }
    }

    /** Called after BotInput has actually applied this HEAD's look and native movement, not after steer alone. */
    public static void acceptRecoveryInputs(ServerPlayer p,BotInput in,long now,boolean lookApplied,boolean moveApplied){
        var net=STATE.get(p.getUUID());
        if(net==null||net.step!=Step.FLY||net.engageRecoveryYield!=null||net.recoveryYield!=null
                ||!lookApplied||!moveApplied||!in.netActive||!in.look||net.steeredAt!=now)return;
        var pack=MacePack.LIVE.get(p.getUUID());
        if(pack==null||!pack.slot.recoveryForNet())return;
        var unit=BotUnit.directory.player(p);
        if(unit==null||!p.connection.hasClientLoaded()||!p.isAlive()||!p.isFallFlying()||p.onGround()||p.isInWater()
                ||p.hurtTime!=0||p.isUsingItem()||!isElytra(p.getItemBySlot(EquipmentSlot.CHEST))
                ||!Float.isFinite(in.yaw)||!Float.isFinite(in.pitch)||p.getYRot()!=in.yaw||p.getXRot()!=in.pitch
                ||InventoryInput.inventoryBusy(p)||in.slotLock>0||!p.containerMenu.getCarried().isEmpty()
                // 接网租约看的是 owned（挂起的空中恢复也算）；别的技能占着手 / 身体改问注册表（X1 第 3 步，不再点名，让出的是 Engage 自己）
                ||pack.recovery.owned()||unit.shadow.holdsExcept(io.github.noncontextual.playerecho.brain.SkillClaims.Resource.HANDS,"slot","recovery")
                ||pack.snap==null||now<pack.snap.tick||now-pack.snap.tick>1)return;
        var lease=new Object();
        if(pack.slot.yieldRecoveryToNet(lease,pack.snap,true)){
            net.engageRecoveryYield=new EngageRecoveryYield(pack.slot,lease,unit.incarnation,WorldScope.id(p));
            net.log(p,"ordinary recovery transferred after native LOOK+MOVE",now);
        }
    }

    private static long now(ServerPlayer p) {
        return p.level().getServer().getTickCount();
    }

    public static boolean deferNewRescue(boolean active,boolean authorized,boolean entryWindow,boolean launching,boolean usableRoute,long snapshotAge) {
        return !active && authorized && entryWindow && launching && usableRoute && snapshotAge>=0 && snapshotAge<=1;
    }

    /** The already validated cross-world launch owns a brief opening-wing window, never an existing rescue. */
    private boolean plannedEntry(ServerPlayer p,long now) {
        if(step!=Step.IDLE || !BotUnit.glide.active())return false;
        var unit=BotUnit.directory.player(p);
        if(unit==null)return false;
        if(BotUnit.glide.pendingOpening(unit,p,now))return true;
        if(unit.shadow==null || unit.shadow.mace.snap==null)return false;
        var snap=unit.shadow.mace.snap;
        return deferNewRescue(step!=Step.IDLE,BotUnit.glide.caller(unit,p)!=null,
                BotUnit.glide.airEntry(unit,now)&&snap.lift.airEntry,unit.shadow.mace.lift.launching(),
                snap.mace.elytraUsable&&!snap.lift.route.isEmpty(),now-snap.tick);
    }

    /**
     * 短程跳（FollowLift.hopOnPlan，作者 2026-11-17）照计划在飞：走下坑沿、空中开翼、往下滑都是计划内的，不按掉落救援接管
     * （ac_flight_bridge_1_downhill 实测：走下沿口那 2 tick 判成「虚空」，救援放一发烟花把兵带到 13 格外；往下滑低于起飞点又会被判「下沉」）。
     * 没开翼时摔落距离到 3（原版开始掉血）、或推演已经没有一条不撞不掉坑的线，照常接。
     * 换回胸甲后的下落（FollowLift.cutFalling：推演落点有地、安全）也是计划内的：11-17 ac_flight_bridge_1 实测换甲后 2 tick 救援判成「虚空」（脚下是沟、
     * 那发烟花实体还在飞），穿回鞘翅带着余劲飞到 47 格外；落点不安全了照常接
     */
    private static boolean hopLaunch(ServerPlayer p) {
        var unit = BotUnit.directory.player(p);
        if (unit == null || unit.shadow == null) return false;
        var lift = unit.shadow.mace.lift;
        return lift.cutFalling() || lift.hopOnPlan() && (p.isFallFlying() || p.fallDistance < 3) && isElytra(p.getItemBySlot(EquipmentSlot.CHEST));
    }

    private boolean run(ServerPlayer p, BotInput in) {
        long now = now(p);
        if (!ENABLED || !p.isAlive()) {
            cancelDive(p);finishRecoveryYield(p,false);
            if (step != Step.IDLE && !p.isAlive()) end(p, "died", now);
            step = Step.IDLE;
            return false;
        }
        if(step!=Step.IDLE && resumeDive(p,in,now))return false;
        if(step!=Step.IDLE && reboundPilot(p,in,now))return false;
        boolean air = !p.onGround() && !p.isInWater() && !p.isPassenger() && !p.onClimbable();
        if (!air) missLogged = false;
        if (step != Step.IDLE) {
            lastHotbarRocket = hotbarOf(p, ItemCaps::flightFirework);
            lastRockets = rockets(p);
            lastGliding = p.isFallFlying();
        }
        if (step == Step.IDLE) {
            if (!air || plannedEntry(p,now) || hopLaunch(p)) return false;
            String miss = missing(p);
            // 不带锤的兵不归这条反射管（也不为它扫地形）
            if ("mace".equals(miss)) return false;
            boolean sink = false;
            // 一 tick 只扫一次脚下（原来滑翔时 voidBelow 和这里各扫一遍）
            String why = danger(p);
            if (air && p.isFallFlying()) {
                // 「已经低于落脚点」按起飞点的高度（记得的，不读世界），不为大脑自己的滑翔每 20 tick 搜一次落点
                double takeoff = why == null ? Double.NaN : NetLandingSites.takeoffY(p, now);
                boolean low = !Double.isNaN(takeoff) && p.getY() < takeoff && p.getDeltaMovement().y < 0;
                glideSink = low && MaceProbe.fireworkBoost(p) == 0 ? glideSink + 1 : 0;
                BotUnit su = BotUnit.directory.player(p);
                int st = su == null ? 3 : (int) Math.max(0, Math.min(3, su.habits.profile().num("tier.glide", 3)));
                sink = glideSink >= GLIDE_SINK[st];
            } else glideSink = 0;
            // 虚空：上升中也接（被抛向上时在顶点前穿好）；摔死 / 岩浆：只在往下掉时接（正常风弹跳落回高台不误触发）
            boolean go = why != null && (why.equals("void") || p.getDeltaMovement().y < 0 && p.fallDistance > 1.3 || sink);
            if (p.isFallFlying() && !sink || !go || striking(p)) return false;
            dangerWhy = why;
            if (miss != null) {
                // 带锤但缺鞘翅 / 烟花 / 耐久：不触发，同一段空中只记一行（AC 统计单列）
                if (!missLogged) {
                    missLogged = true;
                    ModLog.LOG.info("[elytranet] {} not armed: {} at t={}", p.getName().getString(), miss, now);
                    ENTRIES.add(new Entry(p.getName().getString(), -1, now, -1, 0, "-", "not armed: " + miss, now));
                }
                return false;
            }
            BotUnit u = BotUnit.directory.player(p);
            tier = u == null ? 3 : (int) Math.max(0, Math.min(3, u.habits.profile().num("tier.glide", 3)));
            react = REACT[tier];
            trigger = now;
            resetLandingEpisode(p);
            deployed = -1;
            rocketsAtStart = rockets(p);
            equipped = false;
            evadeFrom = -1;
            go(Step.REACT, now);
            if (p.isFallFlying()) {
                // 接管大脑的滑翔：鞘翅已在身上展开，不等反应
                deployed = now;
                go(Step.FLY, now);
            }
        }
        if (!p.isAlive()) return false;
        if (p.onGround() && step.ordinal() <= Step.FLY.ordinal()) {
            if (step == Step.REACT) {
                // 反应期间自己落到了地上（落差判错 / 被推回台上）：不算触发
                step = Step.IDLE;
                return false;
            }
            if (cut && cutGoal != null && InputSession.debug) {
                net.minecraft.world.phys.Vec3 a = p.position();
                ModLog.LOG.info(String.format(java.util.Locale.ROOT, "[divelead] net %s land t=%d at %.2f %.2f %.2f dy %.2f dGoal %.2f ", p.getName().getString(), now, a.x, a.y, a.z,
                        a.y - cutGoal.y(), Math.hypot(a.x - cutGoal.x(), a.z - cutGoal.z())) + io.github.noncontextual.playerecho.brain.core.DiveCut.audit(cutP0, cutP2, cutPc, a.x, a.z, now - cutTick));
                cutGoal = null;
            }
            end(p, "landed " + fmt(p.position()), now);
            landedAt = now;
            if (equipped && isElytra(p.getItemBySlot(EquipmentSlot.CHEST))) go(Step.BACK_OPEN, now);
            else {
                // 出场传送或提前落地可以打断换装，交还输入前让原版关闭背包并归还光标。
                in.screen().requestClose();
                step = Step.IDLE;
                return false;
            }
        }
        if (step.ordinal() >= Step.BACK_OPEN.ordinal()) return back(p, in, now);
        if (step == Step.REACT && now - trigger < react) return false;
        in.netTakeover();
        InventoryInput.reconcileRescueMenu(p);
        switch (step) {
            case REACT -> {
                int hb = hotbarOf(p, ElytraNet::isElytra);
                if (isElytra(p.getItemBySlot(EquipmentSlot.CHEST))) go(Step.DEPLOY, now);
                else if (hb >= 0 && !in.screen().isOpen()) {
                    // 快捷栏有鞘翅：选中右键穿上（身上的胸甲换到这一格）
                    io.github.noncontextual.playerecho.input.Hands.select(p, "elytraNet", hb);
                    BotInput.proposeUse(p, "elytraNet");
                    equipped = true;
                    go(Step.CLICK3, now);
                } else if (in.screen().isOpen() && isElytra(p.containerMenu.getCarried())) {
                    // 大脑换装到一半、鞘翅在光标上：直接点胸甲槽，换下来的胸甲放进第一个空格
                    InventoryInput.clickSlot(p, 6, 0, ClickType.PICKUP);
                    elytraSlot = invSlotOf(p, ItemStack::isEmpty);
                    go(Step.CLICK2, now);
                } else {
                    elytraSlot = invSlotOf(p, ElytraNet::isElytra);
                    if (elytraSlot < 0) {
                        end(p, "no elytra", now);
                        step = Step.IDLE;
                        return false;
                    }
                    if (hb < 0) hotbarMiss++;
                    // 界面已开着（大脑在整理背包）就直接点
                    if (in.screen().isOpen()) {
                        InventoryInput.clickSlot(p, elytraSlot, 0, ClickType.PICKUP);
                        go(Step.CLICK1, now);
                    } else {
                        in.screen().requestOpen();
                        go(Step.OPEN, now);
                    }
                }
            }
            case OPEN -> {
                if (in.screen().isOpen()) {
                    InventoryInput.clickSlot(p, elytraSlot, 0, ClickType.PICKUP);
                    go(Step.CLICK1, now);
                }
            }
            case CLICK1 -> {
                if (now - stepAt >= CLICK_GAP) {
                    InventoryInput.clickSlot(p, 6, 0, ClickType.PICKUP);
                    go(Step.CLICK2, now);
                }
            }
            case CLICK2 -> {
                if (now - stepAt >= CLICK_GAP) {
                    // 换下来的胸甲放进快捷栏的空格（衔接俯冲砸时要右键换回胸甲），没有空格就放回鞘翅原来的格；烟花不在快捷栏时顺手换进来
                    int emptyBar = hotbarOf(p, ItemStack::isEmpty);
                    InventoryInput.clickSlot(p, emptyBar >= 0 ? 36 + emptyBar : elytraSlot, 0, ClickType.PICKUP);
                    int r = hotbarOf(p, ItemCaps::flightFirework);
                    if (r < 0) {
                        int from = invSlotOf(p, ItemCaps::flightFirework);
                        if (from >= 0) InventoryInput.clickSlot(p, from, 8, ClickType.SWAP);
                    }
                    in.screen().requestClose();
                    equipped = true;
                    go(Step.CLICK3, now);
                }
            }
            case CLICK3 -> {
                if (in.screen().isOpen()) in.screen().requestClose();
                else if (isElytra(p.getItemBySlot(EquipmentSlot.CHEST))) go(Step.DEPLOY, now);
                else if (now - stepAt > 6) go(Step.REACT, now - react);
            }
            case DEPLOY, FLY -> fly(p, in, now);
            default -> {}
        }
        in.netActive = true;
        transferRecoveryAfterSteer(p,in,now);
        return true;
    }

    /** 落地后换回胸甲：开背包 → 点胸甲所在格 → 点胸甲槽 → 点回原格 → 关；身上已不是鞘翅就收工 */
    private boolean back(ServerPlayer p, BotInput in, long now) {
        if (!isElytra(p.getItemBySlot(EquipmentSlot.CHEST)) && !in.screen().isOpen()) {
            step = Step.IDLE;
            return false;
        }
        if (now - stepAt > BACK_GIVEUP) {
            // 换回一直没成（界面被大脑关掉之类）：放手，不一直占着按键
            step = Step.IDLE;
            return false;
        }
        if (!p.onGround() && !in.screen().isOpen() && voidBelow(p) && missing(p) == null) {
            // 换回前又掉下去了：重新接管（鞘翅还在身上，直接展开）
            trigger = now;
            resetLandingEpisode(p);
            deployed = -1;
            rocketsAtStart = rockets(p);
            go(Step.DEPLOY, now);
            in.netTakeover();
            fly(p, in, now);
            in.netActive = true;
            return true;
        }
        in.netTakeover();
        switch (step) {
            case BACK_OPEN -> {
                // 胸甲在快捷栏（展开时放进去的）：选中右键一下换上，不开背包（开着背包原版不认移动键，落地速度快时人就滑出台边）
                int chestBar = hotbarOf(p, s -> !s.isEmpty() && !isElytra(s) && s.has(net.minecraft.core.component.DataComponents.EQUIPPABLE)
                        && s.get(net.minecraft.core.component.DataComponents.EQUIPPABLE).slot() == EquipmentSlot.CHEST);
                if (chestBar >= 0 && !in.screen().isOpen()) {
                    io.github.noncontextual.playerecho.input.Hands.select(p, "elytraNet", chestBar);
                    BotInput.proposeUse(p, "elytraNet");
                    step = Step.IDLE;
                    in.netActive = true;
                    return true;
                }
                int chest = invSlotOf(p, s -> !s.isEmpty() && s.has(net.minecraft.core.component.DataComponents.EQUIPPABLE)
                        && s.get(net.minecraft.core.component.DataComponents.EQUIPPABLE).slot() == EquipmentSlot.CHEST && !isElytra(s));
                if (chest < 0) {
                    step = Step.IDLE;
                    return false;
                }
                elytraSlot = chest;
                in.screen().requestOpen();
                go(Step.BACK1, now);
            }
            case BACK1 -> {
                if (in.screen().isOpen() && now - stepAt >= 1) {
                    InventoryInput.clickSlot(p, elytraSlot, 0, ClickType.PICKUP);
                    go(Step.BACK2, now);
                } else if (!in.screen().isOpen()) in.screen().requestOpen();
            }
            case BACK2 -> {
                if (now - stepAt >= CLICK_GAP) {
                    InventoryInput.clickSlot(p, 6, 0, ClickType.PICKUP);
                    go(Step.BACK3, now);
                }
            }
            case BACK3 -> {
                if (now - stepAt >= CLICK_GAP) {
                    InventoryInput.clickSlot(p, elytraSlot, 0, ClickType.PICKUP);
                    in.screen().requestClose();
                    step = Step.IDLE;
                }
            }
            default -> step = Step.IDLE;
        }
        in.netActive = true;
        return true;
    }

    /** 展开 + 飞向落脚点：没在滑翔就按空格边沿；在滑翔就看着航向、按需放烟花 */
    private void fly(ServerPlayer p, BotInput in, long now) {
        var unit = BotUnit.directory.player(p);
        Object task = unit == null ? null : unit.movementTask(p);
        String world = WorldScope.id(p);
        if (task != landingTask || !world.equals(landingWorld)) {
            landingTask = task; landingWorld = world;
            landingHint = null; landingHeightKnown = false; standoffY = Double.NaN;
            if (pilot != null) { failed.clear(); commitSite(p, now, "task changed"); }
        }
        // 第一次定落点在展开时（人已经掉到展开的位置），之后每 20 tick 只核这一格
        if (pilot == null) commitSite(p, now, "deploy");
        else if (now - siteAt >= 20) checkSite(p, now);
        if (refill) {
            // 烟花换进快捷栏 8 格：开界面（滑翔照常）→ 换 → 关
            int from = invSlotOf(p, ItemCaps::flightFirework);
            if (from < 0 || from >= 36 && hotbarOf(p, ItemCaps::flightFirework) >= 0) {
                refill = false;
            } else if (!in.screen().isOpen()) {
                in.screen().requestOpen();
                if (p.isFallFlying()) steer(p, in, now, true);
                return;
            } else {
                InventoryInput.clickSlot(p, from, 8, ClickType.SWAP);
                in.screen().requestClose();
                refill = false;
                if (p.isFallFlying()) steer(p, in, now, true);
                return;
            }
        }
        if (in.screen().isOpen()) {
            in.screen().requestClose();
            if (p.isFallFlying()) steer(p, in, now, true);
            return;
        }
        if (!p.isFallFlying() && cut && !isElytra(p.getItemBySlot(EquipmentSlot.CHEST))) {
            if (io.github.noncontextual.playerecho.brain.core.DiveCut.missed(p.onGround(),
                    new Vec3(p.getX(), p.getY(), p.getZ()), cutGoal)) {
                cut = false;
                cutGoal = null;
                if (pilot != null) pilot.missedLanding(now);
                // 只重走原生换翼 / 展开，不重开episode、不重抽反应或驾驶预算。
                go(Step.REACT, now);
                log(p, "cut missed target plane, re-equip", now);
                return;
            }
            // 自己提前换回了胸甲：照着抛物线掉到落点上，不按键、不重展开
            in.proposeMove("elytraNet", 0, 0); in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, "elytraNet", false);
            return;
        }
        if (!p.isFallFlying()) {
            // 空格边沿：上一 tick 没按这一 tick 按（JumpKey）；断了的滑翔当 tick 重开
            in.propose(io.github.noncontextual.playerecho.brain.control.KeyArbiter.Key.JUMP, "elytraNet", !jumpLast);
            jumpLast = in.jump;
            steer(p, in, now, false);
            if (step == Step.FLY && deployed >= 0) log(p, "glide broken, redeploy", now);
            step = Step.DEPLOY;
            return;
        }
        jumpLast = false;
        if (step == Step.DEPLOY) {
            if (deployed < 0) deployed = now;
            step = Step.FLY;
        }
        if (now - deployed >= CHAIN_SETTLE && evadeFrom < 0 && chainReady(p)) {
            // 第 5 条：稳住了、龙够得着、高度够、烟花还够一次自救——让给大脑的"滑翔顺路锤砸"（MaceDive → EngageSlot → ElytraFlight 俯冲）
            if(pendingDive==null){
                var key=diveKey(p);
                if(key!=null){
                    pendingDive=new DiveTransfer(key,now);
                    MacePack.LIVE.get(p.getUUID()).hook.offerNet(pendingDive);
                }
            }
        }
        steer(p, in, now, true);
    }

    /**
     * 航向：龙近时背龙拉开；龙看得见时在落脚提示外 DRAGON_CLEAR 格守着等衔接俯冲（末地打龙专用）；其余一律交给 NetPilot
     * （design/elytra_net_pilot.md）。驾驶给的方向再过 6 tick 的碰撞推演：撞就在本 tick 转得到的范围里挑一个不撞的，往驾驶想去的那一侧先试
     */
    private void steer(ServerPlayer p, BotInput in, long now, boolean gliding) {
        net.minecraft.world.phys.Vec3 pos = p.position();
        double yaw, pitch;
        boolean rocket = false;
        String world=WorldScope.id(p);
        var observed=observedDragon(p,now);
        if(observed!=null){
            UUID id=observed.id();
            if(!id.equals(evadeDragon)||!world.equals(evadeWorld))evadeFrom=-1;
            evadeDragon=id;evadeWorld=world;evadeKnown=observed.pos();
        }else if(!world.equals(evadeWorld)){
            evadeFrom=-1;evadeDragon=null;evadeWorld=null;evadeKnown=null;
        }
        double dd=evadeKnown==null?Double.NaN:new Vec3(pos.x,pos.y,pos.z).sub(evadeKnown).length();
        evadeFrom=io.github.noncontextual.playerecho.brain.core.NetEvadeGate.observed(evadeFrom,now,dd,DRAGON_NEAR,DRAGON_CLEAR,EVADE_MAX,observed!=null&&gliding);
        boolean evade=gliding&&evadeKnown!=null&&evadeFrom>=0;
        var unit = BotUnit.directory.player(p);
        var pack = MacePack.LIVE.get(p.getUUID());
        boolean knownDragon = unit != null && unit.target instanceof EnderDragon && pack != null && pack.snap != null
                && now >= pack.snap.tick && now-pack.snap.tick <= 1 && pack.snap.target()!=null && pack.snap.target().visible;
        NetPilot.Phase phase = pilot == null ? null : pilot.phase();
        NetLandingSites.Site siteAtDecision = site;
        net.minecraft.world.phys.Vec3 vel0 = p.getDeltaMovement();
        // 累计转角和总时钟是整次兜底的：背龙、守候这几 tick 不是驾驶定的航向，也记进去
        if (gliding && pilot != null) pilot.track(now, new Vec3(vel0.x, vel0.y, vel0.z), p.getYRot());
        // 守候只为等衔接俯冲：带得齐衔接的东西（chainEquipped：开关、档位、烟花 ≥ 4、锤和胸甲在快捷栏；离龙多远、多高正是守候要去凑的，不在这里判）才守，
        // 一次兜底最多 STANDOFF_MAX tick，驾驶的转角 / 时限用完了也不守。带不齐的兵守着就是绕着首领转到烟花用完（评审 11-15）
        boolean standoff = gliding && knownDragon && landingHint != null && landingHeightKnown && pilot != null
                && standoffTicks < STANDOFF_MAX && !pilot.spent(now) && chainEquipped(p);
        if (evade) {
            double ax = pos.x - evadeKnown.x(), az = pos.z - evadeKnown.z();
            yaw = Ballistics.yawTo(ax, az);
            pitch = target != null && pos.y < target.y + 8 ? -25 : -5;
            rocket = gliding;
        } else if (standoff) {
            // 末地打龙：龙看得见、够格衔接时在提示外守着，等大脑那边接手俯冲砸（§2.9 第 5 条，NetFlightTaskCourseTest 钉着）
            standoffTicks++;
            double clearance = Math.max(6, unit.habits.profile().num("mace.minFall", 4) + 2);
            if (Double.isNaN(standoffY)) standoffY = Math.max(pos.y, landingHint.y() + clearance);
            var course = NetFlightSafety.standoff(new Vec3(pos.x,pos.y,pos.z), landingHint, standoffY, p.getDeltaMovement().horizontalDistance(), DRAGON_CLEAR);
            yaw = course.yaw(); pitch = course.pitch(); rocket = gliding && course.rocket();
        } else if (gliding && pilot != null) {
            net.minecraft.world.phys.Vec3 v = p.getDeltaMovement();
            NetPilot.Phase before = pilot.phase();
            var out = pilot.tick(now, new Vec3(pos.x, pos.y, pos.z), new Vec3(v.x, v.y, v.z), p.getYRot(), site == null ? null : site.at(),
                    MaceProbe.fireworkBoost(p), sky);
            if (out.recommit()) {
                // 复飞那一段飞完：刚放弃的落点不要了，重新挑
                if (site != null) failed.add(site.floor());
                commitSite(p, now, "go-around");
            } else if (pilot.fallback() && !fallbackCommitted) commitSite(p, now, "fallback");
            else if (!looked && before == NetPilot.Phase.CLIMB && out.phase() == NetPilot.Phase.CRUISE && site != null && site.tier() != 0
                    && landingHint != null && landingHeightKnown) {
                // 从台子底下 / 台边下面拉上来了：现在看得见首领那片台面，再挑一次（之前看不见的格不能当落点）
                looked = true;
                commitSite(p, now, "looked after climbing");
            }
            yaw = out.yaw(); pitch = out.pitch(); rocket = out.rocket();
            phase = out.phase();
            // 作者 11-14 录像的落法：进场（或兜底滑向能站的顶面）时，算出现在换回胸甲会掉在落点上就在空中换，不滑到脚碰地再开背包
            if (!cut && site != null && (phase == NetPilot.Phase.APPROACH || pilot.fallback()) && MaceProbe.fireworkBoost(p) == 0
                    && !in.screen().isOpen() && !InventoryInput.inventoryBusy(p) && p.containerMenu.getCarried().isEmpty()) {
                int chestBar = hotbarOf(p, s -> !s.isEmpty() && !isElytra(s) && s.has(net.minecraft.core.component.DataComponents.EQUIPPABLE)
                        && s.get(net.minecraft.core.component.DataComponents.EQUIPPABLE).slot() == EquipmentSlot.CHEST);
                net.minecraft.world.phys.Vec3 cv = p.getDeltaMovement();
                if (chestBar >= 0 && io.github.noncontextual.playerecho.brain.core.DiveCut.cut(new Vec3(pos.x, pos.y, pos.z), new Vec3(cv.x, cv.y, cv.z), site.at(),
                        p.getHealth(), CUT_SAFE_DROP, site.support().in(world))) {
                    io.github.noncontextual.playerecho.input.Hands.select(p, "elytraNet", chestBar);
                    BotInput.proposeUse(p, "elytraNet");
                    cut = true;
                    Vec3 cp = new Vec3(pos.x, pos.y, pos.z), cvv = new Vec3(cv.x, cv.y, cv.z);
                    cutGoal = site.at(); cutTick = now;
                    cutP0 = io.github.noncontextual.playerecho.brain.core.DiveCut.fallTo(cp, cvv, cutGoal.y(), 0);
                    cutP2 = io.github.noncontextual.playerecho.brain.core.DiveCut.fallTo(cp, cvv, cutGoal.y(), 2);
                    cutPc = io.github.noncontextual.playerecho.brain.core.DiveCut.cutPoint(cp, cvv, cutGoal);
                    if (InputSession.debug) ModLog.LOG.info(String.format(java.util.Locale.ROOT, "[divelead] net %s cut t=%d lead=%.0f pos %.2f %.2f %.2f vel %.3f %.3f %.3f goal %.2f %.2f %.2f gliding=%s",
                            p.getName().getString(), now, io.github.noncontextual.playerecho.brain.core.DiveCut.DIVE_LEAD, pos.x, pos.y, pos.z, cv.x, cv.y, cv.z, cutGoal.x(), cutGoal.y(), cutGoal.z(), p.isFallFlying()));
                    log(p, String.format(java.util.Locale.ROOT, "dive cut above %.1f hd %.1f vy %.2f hv %.2f", pos.y - site.at().y(),
                            Math.hypot(pos.x - site.at().x(), pos.z - site.at().z()), cv.y, cv.horizontalDistance()), now);
                    rocket = false;
                }
            }
        } else {
            yaw = p.getYRot();
            pitch = gliding ? NO_ROCKET_PITCH : 0;
        }
        // Native item transactions retain their exact click order; only flight LOOK remains active.
        if (refill || in.screen().isOpen() || InventoryInput.rescueItemBusy(p)) rocket = false;
        // 要放烟花但快捷栏没有：背包里还有就换进快捷栏（fly 里开界面换），一发都没有就别抬头失速，顺着滑向落脚点
        if (rocket && hotbarOf(p, ItemCaps::flightFirework) < 0) {
            if (invSlotOf(p, ItemCaps::flightFirework) >= 0) refill = true;
            else pitch = Math.max(pitch, NO_ROCKET_PITCH);
        }
        float cy = p.getYRot(), cp = p.getXRot();
        float maxTurn = 30f + 15f * tier;
        float dy = Mth.wrapDegrees((float) yaw - cy);
        float ny = cy + Mth.clamp(dy, -maxTurn, maxTurn);
        float np = cp + Mth.clamp((float) pitch - cp, -maxTurn, maxTurn);
        collisionSamples = 0;
        // No native item action executes until this steer call returns to BotInput.head.
        int boost = gliding ? MaceProbe.fireworkBoost(p) : 0;
        if (gliding) {
            var current = forecast(p, ny, np, boost);
            if (pilot != null) {
                var decision = pilot.takeGoAround(now);
                if (decision != null) pendingTrace = new GoAroundTrace(decision,siteAtDecision,current);
            }
            if (!current.clear()) {
                rocket = false;
                blockedTicks++;
                // 只在本 tick 转得到的范围里挑；先试驾驶想转的那一侧（原来总是先左，连着被挡就一直往左转成圈）
                int first = dy < 0 ? -1 : 1;
                // 累计转角到了硬上限：先试往回转的那一侧（避让也不能把它推成一圈）
                if (pilot != null && Math.abs(pilot.turned()) >= NetPilot.HARD_TURN) first = pilot.turned() > 0 ? -1 : 1;
                float[] pitches = phase == NetPilot.Phase.CLEAR ? new float[]{0, 15} : pitch < 0 ? new float[]{-35, 35} : new float[]{35, -35};
                double best = current.distance();
                boolean found = false;
                for (int side : new int[]{first, -first}) {
                    for (float avoidPitch : pitches) {
                        float ay = cy + side * maxTurn;
                        float ap = cp + Mth.clamp(avoidPitch - cp, -maxTurn, maxTurn);
                        var alternate = forecast(p, ay, ap, boost);
                        if (alternate.clear() || alternate.distance() > best) {
                            ny = ay; np = ap; best = alternate.distance();
                            if (alternate.clear()) { found = true; break; }
                        }
                    }
                    if (found) break;
                }
                if (blockedTicks >= OBSTRUCTED && pilot != null) {
                    net.minecraft.world.phys.Vec3 v = p.getDeltaMovement();
                    pilot.obstructed(now, new Vec3(pos.x, pos.y, pos.z), v.horizontalDistance() > 0.05 ? io.github.noncontextual.playerecho.brain.core.Ballistics.yawTo(v.x, v.z) : cy, sky);
                    blockedTicks = 0;
                }
            } else {
                blockedTicks = 0;
                if (rocket) {
                    var boostedForecast = forecast(p, ny, np, Math.max(boost, NetFlightSafety.TICKS));
                    if (!boostedForecast.clear()) rocket = false;
                }
            }
        }
        in.proposeLook("elytraNet", true, ny, Mth.clamp(np, -90f, 90f));
        if (rocket && gliding && now - lastRocket >= ROCKET_GAP && boost == 0) {
            int slot = hotbarOf(p, ItemCaps::flightFirework);
            if (slot >= 0) {
                io.github.noncontextual.playerecho.input.Hands.select(p, "elytraNet", slot);
                BotInput.proposeUse(p, "elytraNet");
                lastRocket = now;
            }
        }
        steeredAt=now;
        if (InputSession.debug && now % 10 == 0) log(p, "steer target=" + targetWhy + " phase=" + phase + " pitch=" + in.pitch
                + " hint=" + landingHint + " boost=" + boost + " rocket=" + rocket + " samples=" + collisionSamples
                + (pilot == null ? "" : " go=" + pilot.goArounds() + " turned=" + Math.round(pilot.turned()) + " fallback=" + pilot.fallback()), now);
    }

    private record DiveOrder(int pool,int seq,int heard,boolean held,UUID hunt,Object mode) {}

    private DiveTransfer.Key diveKey(ServerPlayer p){
        var unit=BotUnit.directory.player(p);
        if(unit==null||!(unit.target instanceof EnderDragon dragon)||!dragon.isAlive())return null;
        int pool=-1,seq=unit.view.seq();
        if(!unit.standalone()){
            String name = p.getName().getString().toLowerCase(Locale.ROOT);
            if (!BotUnit.directory.nullSquadOrder(name, unit.heardSquad, seq)) return null;
            pool = unit.heardSquad;
        }
        var order=new DiveOrder(pool,seq,unit.view.seq(),unit.command.held(),unit.command.hunt(),unit.command.mode());
        return new DiveTransfer.Key(trigger,unit.incarnation,WorldScope.id(p),dragon.getUUID(),dragon.getId(),order);
    }

    static boolean sameDiveTask(ServerPlayer p,DiveTransfer offer){
        var net=STATE.get(p.getUUID());return net!=null&&offer.key().equals(net.diveKey(p));
    }

    private boolean otherDiveOwners(ServerPlayer p,MacePack pack,long now){
        var shadow=pack==null?null:pack.shell.shadow;
        return pack==null||shadow==null||pack.slot.busy()&&!pack.slot.ownsNet(pendingDive)
                ||shadow.holdsExcept(io.github.noncontextual.playerecho.brain.SkillClaims.Resource.HANDS,"slot","recovery")||p.isUsingItem();
    }

    /** This runs after native takeover/steer, immediately before returning the still-owning Net frame. */
    private void transferRecoveryAfterSteer(ServerPlayer p,BotInput in,long now){
        var offer=pendingDive;var pack=MacePack.LIVE.get(p.getUUID());
        if(recoveryYield!=null||offer==null||pack==null||!pack.recovery.active()||!in.netActive||steeredAt!=now
                ||step!=Step.FLY||!p.isFallFlying()||now-deployed<CHAIN_SETTLE||evadeFrom>=0||refill
                ||p.hurtTime!=0||InventoryInput.inventoryBusy(p)||otherDiveOwners(p,pack,now)||!chainReady(p)
                ||!isElytra(p.getItemBySlot(EquipmentSlot.CHEST))||!offer.matches(diveKey(p),now)
                ||pack.snap==null||now<pack.snap.tick||now-pack.snap.tick>1||!MaceDive.netReady(pack.snap,pack.habits.profile())||pack.snap.target().id!=offer.key().targetEntity())return;
        var unit=BotUnit.directory.player(p);var lease=new Object();
        if(unit!=null&&pack.recovery.yieldToNet(lease,pack.snap,true)){
            recoveryYield=new RecoveryYield(pack.recovery,lease,unit.incarnation,WorldScope.id(p));
            log(p,"air recovery transferred to native Net",now);
        }
    }

    private void forgetRecoveryYield(){
        var ordinary=engageRecoveryYield;engageRecoveryYield=null;
        if(ordinary!=null)ordinary.controller().finishRecoveryNetLease(ordinary.lease(),false);
        var yielded=recoveryYield;recoveryYield=null;
        if(yielded!=null)yielded.controller().finishNetLease(yielded.lease(),false);
    }

    private void finishRecoveryYield(ServerPlayer p,boolean received){
        var ordinary=engageRecoveryYield;engageRecoveryYield=null;
        if(ordinary!=null){
            var unit=BotUnit.directory.player(p);
            boolean same=unit!=null&&ordinary.life().equals(unit.incarnation)
                    &&ordinary.world().equals(WorldScope.id(p));
            ordinary.controller().finishRecoveryNetLease(ordinary.lease(),!received&&same&&p.isAlive()&&!p.onGround()&&!p.isInWater());
        }
        var yielded=recoveryYield;recoveryYield=null;if(yielded==null)return;
        var unit=BotUnit.directory.player(p);
        boolean same=unit!=null&&yielded.life().equals(unit.incarnation)
                &&yielded.world().equals(WorldScope.id(p));
        boolean resume=!received&&same&&p.isAlive()&&!p.onGround()&&!p.isInWater();
        yielded.controller().finishNetLease(yielded.lease(),resume);
    }

    private void cancelDive(ServerPlayer p){
        if(pendingDive==null)return;
        var offer=pendingDive;pendingDive=null;offer.cancel();
        var pack=MacePack.LIVE.get(p.getUUID());if(pack!=null)pack.slot.rejectNet(offer);
    }

    /** Both preparation poses require real grants; Net remains the safety owner through initialization. */
    private boolean resumeDive(ServerPlayer p,BotInput in,long now){
        if(pendingDive==null)return false;
        var offer=pendingDive;var key=diveKey(p);var pack=MacePack.LIVE.get(p.getUUID());
        boolean receiver=pack!=null&&pack.snap!=null&&now>=pack.snap.tick&&now-pack.snap.tick<=1
                &&MaceDive.netReady(pack.snap,pack.habits.profile())
                &&key!=null&&pack.snap.target().id==key.targetEntity();
        var shadow=pack==null?null:pack.shell.shadow;
        boolean unoccupied=pack!=null&&shadow!=null&&(!pack.slot.busy()||pack.slot.ownsNet(offer))
                &&!shadow.holdsExcept(io.github.noncontextual.playerecho.brain.SkillClaims.Resource.HANDS,"slot")&&!p.isUsingItem();
        boolean eligible=unoccupied&&step==Step.FLY&&lastGliding&&p.isFallFlying()&&evadeFrom<0&&!refill
                &&!InventoryInput.inventoryBusy(p)&&p.hurtTime==0&&chainReady(p)
                &&isElytra(p.getItemBySlot(EquipmentSlot.CHEST));
        if(!eligible||!offer.matches(key,now)){
            cancelDive(p);return false;
        }
        if(!receiver)return false;
        if(!offer.adopted()){
            pack.slot.adoptNet(offer,key,now);
            return false;
        }
        if(!offer.commit(key,now))return false;
        pendingDive=null;
        finishRecoveryYield(p,true);
        CHAINS.put(p.getUUID(),now);end(p,"chained to a dive after initialized input grant",now);step=Step.IDLE;
        return true;
    }

    /** 衔接俯冲的条件（§2.9 第 5 条）：在追龙、锤包在跑、锤和胸甲在快捷栏、烟花 ≥ CHAIN_ROCKETS、比龙身体底高 ≥ mace.minFall、水平 CHAIN_RANGE 内 */
    private static boolean chainReady(ServerPlayer p) {
        if (!chainEquipped(p) || !(BotUnit.directory.player(p).target instanceof EnderDragon d)) return false;
        double minFall = BotUnit.directory.player(p).habits.profile().num("mace.minFall", 4);
        return p.getY() - d.getBoundingBox().minY >= minFall && Math.hypot(d.getX() - p.getX(), d.getZ() - p.getZ()) <= CHAIN_RANGE;
    }

    /** 衔接俯冲里不看位置的那一半：开关、在追活着的龙、档位、烟花 ≥ CHAIN_ROCKETS、锤和胸甲在快捷栏。守候按这个判（位置正是守候要去凑的） */
    private static boolean chainEquipped(ServerPlayer p) {
        if (!CHAIN) return false;
        BotUnit u = BotUnit.directory.player(p);
        if (u == null || u.combatDefendOnly() || !(u.target instanceof EnderDragon d) || !d.isAlive() || MacePack.LIVE.get(p.getUUID()) == null) return false;
        if(u.habits.profile().num("tier.glide",0)<1||u.habits.profile().num("tier.maceSmash",0)<1)return false;
        if (rockets(p) < CHAIN_ROCKETS || hotbarOf(p, ItemCaps::mace) < 0) return false;
        return hotbarOf(p, s -> !s.isEmpty() && !isElytra(s) && s.has(net.minecraft.core.component.DataComponents.EQUIPPABLE)
                && s.get(net.minecraft.core.component.DataComponents.EQUIPPABLE).slot() == EquipmentSlot.CHEST) >= 0;
    }

    /** 测量用：这名兵上一次衔接俯冲的 tick；没有为 Long.MIN_VALUE */
    public static long lastChain(UUID id) {
        return CHAINS.getOrDefault(id, Long.MIN_VALUE / 2);
    }

    // ---------------- 判定 ----------------

    /** 缺什么：不带锤为 "mace"（不归这条反射管）；没鞘翅 / 鞘翅耐久到头 / 没烟花各一句；都有为 null */
    public static String missing(ServerPlayer p) {
        boolean mace = false, rocket = false, elytra = isElytra(p.getItemBySlot(EquipmentSlot.CHEST)) || isElytra(p.containerMenu.getCarried()), worn = false;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (ItemCaps.mace(s)) mace = true;
            if (ItemCaps.flightFirework(s)) rocket = true;
            if (isElytra(s)) elytra = true;
            if (ItemCaps.glider(s) && !isElytra(s)) worn = true;
        }
        if (ItemCaps.glider(p.getItemBySlot(EquipmentSlot.CHEST)) && !elytra) worn = true;
        if (!mace) return "mace";
        if (!elytra) return worn ? "elytra durability" : "no elytra";
        if (!rocket) return "no rockets";
        return null;
    }

    public static boolean isElytra(ItemStack s) {
        return ItemCaps.glider(s) && s.getDamageValue() < s.getMaxDamage() - 1;
    }

    /** An accepted attack may finish crossing its last legally observed target part. */
    public static boolean striking(ServerPlayer p) {
        var unit = BotUnit.directory.player(p);
        if (unit == null || !(unit.target instanceof EnderDragon dragon) || !dragon.isAlive()
                || !WorldScope.same(dragon, p)) return false;
        var pack = MacePack.LIVE.get(p.getUUID());
        if ((pack == null || pack.shell != unit) && unit.shadow != null) pack = unit.shadow.mace;
        long now = now(p);
        if (pack == null || pack.shell != unit || pack.snap == null || now < pack.snap.tick || now - pack.snap.tick > 1
                || !WorldScope.same(p, pack.snap.lift.contextKey) || !unit.incarnation.equals(pack.snap.lift.lifeKey)
                || !pack.netStrikeActive()) return false;
        var view = pack.snap.target();
        return view != null && view.id == dragon.getId() && view.dragonStrike != null
                && view.dragonStrike.belongs(dragon.getUUID(), p.level(), unit.incarnation)
                && view.dragonStrike.crossing(view.id, now, io.github.noncontextual.playerecho.brain.skill.mace.AirStrike.UNSEEN_LIMIT, new Vec3(p.getX(), p.getY(), p.getZ()), p.getDeltaMovement().y);
    }

    /** 脚下有致命危险（§2.9 不分维度）：见 danger */
    static boolean voidBelow(ServerPlayer p) {
        return danger(p) != null;
    }

    /**
     * 脚下碰撞箱那一片（4 角 + 中心列）往下的第一块：到虚空底部 / LOOK_DOWN 格都没有为 "void"（这一片全是才算）；中心列落点是岩浆为 "lava"；
     * 落点不是水、按 FallModel（已摔距离 + 落差，保护 / 抗性同 DescendProbe）预计伤害 ≥ 血量 + 吸收为 "lethal"。都不是为 null
     */
    public static String danger(ServerPlayer p) {
        ServerLevel w = p.level();
        var b = p.getBoundingBox();
        double bottom = VoidZones.bottom(w, p.getX(), p.getZ());
        int y0 = Mth.floor(b.minY - 1e-3);
        double[][] cols = {{p.getX(), p.getZ()}, {b.minX, b.minZ}, {b.minX, b.maxZ}, {b.maxX, b.minZ}, {b.maxX, b.maxZ}};
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        int top = Integer.MIN_VALUE;
        boolean lava = false, water = false;
        for (int i = 0; i < cols.length; i++) {
            int x = Mth.floor(cols[i][0]), z = Mth.floor(cols[i][1]);
            int y = ColumnProbe.firstBelow(w, m, x, z, y0, (int) Math.max(y0 - LOOK_DOWN, Math.ceil(bottom)));
            if (y == ColumnProbe.NONE || y <= top) continue;
            var fs = w.getFluidState(m.set(x, y, z));
            top = y;
            lava = fs.is(net.minecraft.tags.FluidTags.LAVA);
            water = fs.is(net.minecraft.tags.FluidTags.WATER);
        }
        if (top == Integer.MIN_VALUE) return "void";
        if (lava) return "lava";
        if (water) return null;
        double h = p.getY() - (top + 1);
        var res = p.getEffect(net.minecraft.world.effect.MobEffects.RESISTANCE);
        double prot = net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageProtection(w, p, w.damageSources().fall());
        io.github.noncontextual.playerecho.brain.core.FallModel fm = new io.github.noncontextual.playerecho.brain.core.FallModel(
                p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SAFE_FALL_DISTANCE),
                p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FALL_DAMAGE_MULTIPLIER), prot, res == null ? 0 : res.getAmplifier() + 1);
        return fm.damage(p.fallDistance + Math.max(0, h)) >= p.getHealth() + p.getAbsorptionAmount() ? "lethal" : null;
    }

    /** 每兵的滑翔俯仰（习惯 glideStyle）；-Dplayerecho.glideStyle=false 回到所有人同一组固定值 */
    static final boolean GLIDE_STYLE = !"false".equalsIgnoreCase(SwitchRegistry.property("playerecho.glideStyle"));

    private static NetPilot pilotFor(ServerPlayer p) {
        BotUnit u = BotUnit.directory.player(p);
        if (u == null || !GLIDE_STYLE) return new NetPilot();
        var h = u.habits.profile();
        return new NetPilot(h.required("glideStyle.levelPitch"), h.required("glideStyle.climbPitch"), h.required("glideStyle.divePitch"),
                h.required("glideStyle.wander"), p.getUUID().getLeastSignificantBits());
    }

    private void commitSite(ServerPlayer p, long now, String why) {
        hint(p, now);
        if (pilot == null) pilot = pilotFor(p);
        boolean fb = pilot.fallback();
        site = NetLandingSites.commit(p, landingHeightKnown ? landingHint : null, fb, failed, now);
        target = site == null ? null : new net.minecraft.world.phys.Vec3(site.at().x(), site.at().y(), site.at().z());
        targetWhy = site == null ? "none" : site.why();
        fallbackCommitted = fb;
        siteAt = now;
        sky = NetLandingSites.sky(p);
        log(p, "site " + why + ": " + targetWhy + " " + (target == null ? "-" : fmt(target)) + " failed=" + failed.size(), now);
    }

    /** 每 20 tick 核一次定下的那一格：拆了就换；有人站上去了，还没进场就换，进场了照落（落地范围按台面算） */
    private void checkSite(ServerPlayer p, long now) {
        siteAt = now;
        if (site == null) { commitSite(p, now, "retry"); return; }
        hint(p, now);
        // 首领走远了（台面落点离新的提示 MOVED 格以上）、还没进场：跟着换到他现在的台面
        if (site.tier() == 0 && landingHint != null && landingHeightKnown && pilot.phase() != NetPilot.Phase.APPROACH
                && Math.hypot(site.at().x() - landingHint.x(), site.at().z() - landingHint.z()) > MOVED) {
            commitSite(p, now, "leader moved");
            return;
        }
        var c = NetLandingSites.check(p, site);
        site = c.site();
        if (c.status() == NetLandingSites.Check.GONE || c.status() == NetLandingSites.Check.OCCUPIED && pilot.phase() != NetPilot.Phase.APPROACH) {
            failed.add(site.floor());
            commitSite(p, now, c.status().name().toLowerCase(Locale.ROOT));
        }
    }

    /** 落脚提示（已听到的命令 / 首领位置，不读活着的目标）与它的高度是不是独立知道的；看不到新的就留着上一次的 */
    private void hint(ServerPlayer p, long now) {
        var unit = BotUnit.directory.player(p);
        if (unit == null || now - unit.view.tick() < 0 || now - unit.view.tick() > 4) return;
        String world = WorldScope.id(p);
        var caller = BotUnit.glide.caller(unit, p);
        Vec3 call = caller != null && WorldScope.same(caller, p)
                ? new Vec3(caller.getX(), caller.getY(), caller.getZ()) : null;
        Vec3 hint = NetLandingHint.select(world, unit.view, unit.order(), unit.command.rememberedLeader(world), call);
        Vec3 heightSource = call;
        var heard = unit.orderHeard;
        if (heightSource == null && heard != null && heard.temp() != null && heard.temp().known() != null
                && world.equals(heard.temp().known().world())) heightSource = heard.temp().known().vec();
        if (heightSource == null && heard != null && heard.order() != null && heard.order().dest() != null
                && world.equals(heard.order().dest().world())) heightSource = heard.order().dest().vec();
        if (heightSource == null && unit.view.fixed() != null
                && (unit.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.POINT
                    || unit.view.anchor() == io.github.noncontextual.playerecho.brain.core.OrderView.Anchor.ROUTE))
            heightSource = unit.view.fixed().pos();
        if (heightSource == null && !Double.isFinite(unit.huntBearing())) heightSource = unit.command.rememberedLeader(world);
        var height = NetLandingHint.height(hint, heightSource, p.getY());
        landingHint = height == null ? null : height.point();
        landingHeightKnown = height != null && height.known();
    }

    /** The target was acquired by normal senses; identity is not permission to read its live position. */
    private record DragonObservation(UUID id,Vec3 pos) {}
    private DragonObservation observedDragon(ServerPlayer p,long now) {
        var unit=BotUnit.directory.player(p);
        if(unit==null||!(unit.target instanceof EnderDragon dragon)||!WorldScope.same(dragon, p))return null;
        var pack=MacePack.LIVE.get(p.getUUID());
        if((pack==null||pack.shell!=unit)&&unit.shadow!=null)pack=unit.shadow.mace;
        if(pack==null||pack.shell!=unit||pack.snap==null||now<pack.snap.tick||now-pack.snap.tick>1
                ||!WorldScope.same(p, pack.snap.lift.contextKey)||!unit.incarnation.equals(pack.snap.lift.lifeKey))return null;
        var view=pack.snap.target();
        return view!=null&&view.visible&&view.id==dragon.getId()&&view.pos!=null
                &&Double.isFinite(view.pos.x())&&Double.isFinite(view.pos.y())&&Double.isFinite(view.pos.z())
                ?new DragonObservation(dragon.getUUID(),view.pos):null;
    }

    /** Called at both actual rescue triggers, including falling again during native chestplate return. */
    private void resetLandingEpisode(ServerPlayer p) {
        var unit = BotUnit.directory.player(p);
        landingTask = unit == null ? null : unit.movementTask(p);
        landingWorld = WorldScope.id(p);
        landingHint = null; landingHeightKnown = false; standoffY = Double.NaN; standoffTicks = 0; cut = false;
        NetLandingSites.release(p.getUUID());
        site = null; target = null; pilot = null; sky = null; fallbackCommitted = false; looked = false; failed.clear();
        evadeFrom = -1; evadeDragon = null; evadeWorld = null; evadeKnown = null;
        siteAt = Long.MIN_VALUE / 2;
        collisionSamples = blockedTicks = 0;
    }

    /**
     * 6 tick 碰撞推演的每一格：空为 CLEAR；碰到定下的落点那一层（LAND_R 格内、顶面同高、侧面不撞）为 LAND；
     * 驾驶进了 fallback 时碰到任何能站的顶面（下落不太快）也是 LAND；其余碰撞为 BLOCK
     */
    private NetFlightSafety.Forecast forecast(ServerPlayer p, float yaw, float pitch, int boost) {
        net.minecraft.world.phys.Vec3 pos = p.position(), velocity = p.getDeltaMovement();
        boolean any = pilot != null && pilot.fallback() && velocity.y > ANY_LAND_VY;
        return NetFlightSafety.forecast(new Vec3(pos.x, pos.y, pos.z), new Vec3(velocity.x, velocity.y, velocity.z),
                yaw, pitch, boost, at -> {
                    collisionSamples++;
                    var box = p.getBoundingBox().move(at.x() - pos.x, at.y() - pos.y, at.z() - pos.z);
                    var w = p.level();
                    for (BlockPos cell : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ),
                            BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
                        if (!w.hasChunkAt(cell) || !w.getWorldBorder().isWithinBounds(cell) || cell.getY() > w.getMaxY()
                                || cell.getY() >= w.getMinY() && StandingSite.danger(w.getBlockState(cell))) return NetFlightSafety.Cell.BLOCK;
                    }
                    if (w.noCollision(p, box)) return NetFlightSafety.Cell.CLEAR;
                    if (velocity.y > 0) return NetFlightSafety.Cell.BLOCK;
                    // Verified support contact terminates the forecast instead of causing endless flare-away.
                    if (site != null) {
                        double top = site.at().y();
                        if (Math.hypot(at.x() - site.at().x(), at.z() - site.at().z()) <= LAND_R && at.y() <= top + .05 && at.y() >= top - .6
                                && landsOn(p, w, box, at, top)) return NetFlightSafety.Cell.LAND;
                    }
                    if (any) {
                        BlockPos c = BlockPos.containing(at.x(), at.y(), at.z());
                        for (BlockPos f : new BlockPos[]{c, c.below()}) {
                            net.minecraft.world.phys.Vec3 support = StandingSite.stand(w, f, p, false);
                            if (support != null && at.y() <= support.y + .05 && at.y() >= support.y - .6 && landsOn(p, w, box, at, support.y))
                                return NetFlightSafety.Cell.LAND;
                        }
                    }
                    return NetFlightSafety.Cell.BLOCK;
                });
    }

    /** 那一点脚下是 top 高的顶面、身体抬到顶面上不撞（侧墙 / 屋檐照样算撞） */
    private static boolean landsOn(ServerPlayer p, ServerLevel w, net.minecraft.world.phys.AABB box, Vec3 at, double top) {
        net.minecraft.world.phys.Vec3 support = StandingSite.stand(w, BlockPos.containing(at.x(), top - .01, at.z()), p, false);
        return support != null && Math.abs(support.y - top) < .01 && w.noCollision(p, box.move(0, top - at.y() + .001, 0));
    }

    // ---------------- 物品 ----------------

    static int rockets(ServerPlayer p) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (ItemCaps.flightFirework(inv.getItem(i))) n += inv.getItem(i).getCount();
        return n;
    }

    private static int hotbarOf(ServerPlayer p, java.util.function.Predicate<ItemStack> match) {
        for (int i = 0; i < 9; i++) if (match.test(p.getInventory().getItem(i))) return i;
        return -1;
    }

    /** 背包里（快捷栏 + 主区）第一件满足 match 的东西在 PlayerScreenHandler 里的格号（快捷栏 36–44、主区 9–35）；没有为 −1 */
    private static int invSlotOf(ServerPlayer p, java.util.function.Predicate<ItemStack> match) {
        var inv = p.getInventory();
        for (int i = 9; i < 36; i++) if (match.test(inv.getItem(i))) return i;
        for (int i = 0; i < 9; i++) if (match.test(inv.getItem(i))) return 36 + i;
        return -1;
    }

    // ---------------- 记录 ----------------

    private void go(Step s, long now) {
        step = s;
        stepAt = now;
    }

    private void end(ServerPlayer p, String result, long now) {
        NetLandingSites.release(p.getUUID());
        cancelDive(p);finishRecoveryYield(p,false);
        Entry e = new Entry(p.getName().getString(), tier, trigger, deployed, rocketsAtStart - rockets(p),
                target == null ? "none" : targetWhy + " " + fmt(target), dangerWhy + ": " + result, now);
        ENTRIES.add(e);
        if (ENTRIES.size() > 10_000) ENTRIES.remove(0);
        ModLog.LOG.info(String.format(Locale.ROOT, "[elytranet] %s tier %d trigger t=%d deployed %s rockets %d target %s -> %s at t=%d", e.unit(), e.tier(),
                e.trigger(), e.deployed() < 0 ? "never" : "t=" + e.deployed() + " (+" + (e.deployed() - e.trigger()) + ")", e.rockets(), e.target(), e.result(), now));
    }

    private void log(ServerPlayer p, String what, long now) {
        if (InputSession.debug) ModLog.LOG.info("[elytranet] {} {} t={}", p.getName().getString(), what, now);
    }

    private static String fmt(net.minecraft.world.phys.Vec3 v) {
        return String.format(Locale.ROOT, "(%.1f %.1f %.1f)", v.x, v.y, v.z);
    }
}
