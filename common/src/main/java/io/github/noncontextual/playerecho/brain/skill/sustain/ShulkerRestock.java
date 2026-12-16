package io.github.noncontextual.playerecho.brain.skill.sustain;

import io.github.noncontextual.playerecho.brain.control.DropAtom;
import io.github.noncontextual.playerecho.brain.control.PickupAtom;
import io.github.noncontextual.playerecho.brain.control.nav.Moves;
import io.github.noncontextual.playerecho.brain.core.*;
import io.github.noncontextual.playerecho.brain.data.PickupRequests;
import io.github.noncontextual.playerecho.brain.skill.*;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * One real stack per trip. World placement, inventory transfer, break and pickup are observed, never fabricated.
 * 服务补给（v3_contracts §6 M5-S）：「要不要补给」只由需要层（supplyDue）与主技能选择决定，这里不按情境自判；{@link #feasible} 只看手段
 * （身上有装着缺的东西的盒、有落点、此刻安全）。新一趟只在被选为主技能时开始；自己的盒子界面开着时续做到关上（{@link #continues}）
 */
public final class ShulkerRestock implements Skill, io.github.noncontextual.playerecho.brain.skill.escape.SupplyGap {
    // Phase numbers are also consumed by ShulkerProbe.
    private static final int IDLE=0, FETCH=1, PLACE=4, OPEN=5, BREAK=8, PICKUP=9;
    private static final String[] PHASES={"IDLE","FETCH",null,null,"PLACE","OPEN",null,null,"BREAK","PICKUP"};
    /** 调试（11-05 作者实机：Wraith 挖潜影盒挖不掉，补给无日志）：阶段变化、BREAK 每 10 tick 与按 / 松左键变化时交出一行（本 tick 决定之后），宿主 debug 时装上 */
    public static volatile java.util.function.Consumer<String> debug;
    private int loggedPhase=-1;
    private boolean loggedHeld;
    /** 一趟交互的截止（tick）；H3 失败站点也记这么久：到期前新一趟换站点，不原样重来 */
    static final int DEADLINE=600;
    /** 掉落的盒子离盒位多远内算本趟的（同 SupplyJobs.dropped 的 Box(site).expand(4)，按轴量） */
    static final double DROP_REACH=4;
    /** 补给手段的安全：看得见的敌人或当前目标在这么多格内、刚挨打 → 不开始、不接着做 */
    public static final double SAFE_RANGE=MovementPolicy.supplySafeRange();
    /** 威胁之后安静这么多 tick 才开始 / 接着做 */
    static final int QUIET=30;
    /** 拉开到安全距离后等补给接手的上限（tick）：安静期 + 一次扫描（RetreatGap 与士兵珍珠为补给拉开共用） */
    public static final int SUPPLY_HOLD=QUIET+ShulkerRestock.SCAN;
    /** 敲盒的耐心（档 3，tick）：在 BREAK 里实际在敲（含取镐、等选格）累计超过 BREAK_TICKS ×（1 + (3 − tier.reaction) / 3）还没敲掉 → 这一趟失败 */
    static final int BREAK_TICKS=120;
    /** 末影箱补给（restock_gates_auto_1115 §一）另用的两类资源：药水（饮用 / 喷溅 / 滞留合一类）、附魔金苹果；潜影盒补给不扫这两类 */
    public static final int ENDER_POTION=10, ENDER_GAPPLE=11;
    /** 金苹果（末影箱补给与附魔金苹果分开算，作者 11-17） */
    public static final int ENDER_GOLDEN=12;
    /** SA1210 §4：存放一趟（只存不取）的资源号 = ShulkerProbe.KINDS */
    public static final int STASH=17;
    /** SA1210 §3：留下末影箱时队友算「附近」的半径（格，同现成箱子的查表半径 MAP_RANGE）；效用参数是习惯 supply.*（defaults.json） */
    static final double LEAVE_RADIUS=16;
    /**
     * 地图里现成的潜影盒 / 末影箱（restock_gates_auto_1115 §四，作者 11-16）：不在交战 MAP_RANGE 格内、交战中 MAP_COMBAT_RANGE 格内就走过去开，
     * 不放不挖；超过照旧自己放。MAP_WALK tick 还没走到触及内 = 走不过去，这一格记失败、这一趟放弃（AI 助手代定）
     */
    public static final double MAP_RANGE=16, MAP_COMBAT_RANGE=6;
    static final int MAP_WALK=200;
    /** 这一趟用的是地图里现成的箱子（没有放、敲、捡；不进检查点） */
    private boolean map;
    private Vec3 mapStand;
    private final BooleanSupplier handsFree;
    private int phase, source=-1, dest=-1, resource=-1, generation;
    private Vec3 site, approach, returning;
    private long started, sent=Long.MIN_VALUE/2, next, quietUntil;
    private long unavailableAt=-1;
    private boolean active;
    /** SA1210 §1：这一趟已经为腾格丢过一组（一趟最多丢一次）；最近一次看到威胁的 tick（留不留末影箱用） */
    private boolean droppedThisTrip;
    private long lastThreat=Long.MIN_VALUE/2;
    /** 背包取盒（FETCH）与开盒取物（OPEN）的事务（invTxn，first_principles_1104 S2-6）；结果出来前每 tick 重交 */
    private InvTxn txn;
    /** PICKUP 阶段（H4）：走向掉落盒子实际位置的 pickup 原子；背包满先 drop 一组最便宜的（价值表 = pickupNeeded.json，与 PickupNeeded 同一份） */
    private PickupAtom pickup;
    private DropAtom drop;
    private final PickupRequests.Params values;
    /** Recovery precondition (first_principles_1104 S2-5): box within recoverRange and, when following, the leader too; habits supply.*. */
    private final double recoverRange;
    private final int abandonPatience;
    /** First tick the recovery precondition failed in this away spell; -1 while it holds. Runtime only, not checkpointed. */
    private long awaySince=-1;
    private Abandon abandoned;
    /** 本趟在 BREAK 里实际敲了多少 tick（运行时，不进检查点）；取镐事务这一趟已经试过（成没成都不重试） */
    private int breakTicks;
    private boolean toolTried;
    /** 取镐没找到能放的快捷栏格时隔几 tick 再试（E1 统一后的重取；放盒到敲盒之间最多等 MiningChoice.waitLimit） */
    /** 取镐没取成（backoff_audit_1207 §6.9 a30）：INV TOOL_KEY，前提 = 镐在背包的格号 + 快捷栏物品签名，TOOL_RETRY 作半衰期 */
    static final int TOOL_RETRY=5;
    static final long TOOL_KEY=AtomFailMemory.key("restock:tool");
    static long toolPremise(Snapshot s,int from) { return AtomFailMemory.sig(from,java.util.Arrays.hashCode(s.inv.hotbarItems)); }
    /** 最近一次 tick / skipped 拿到的失败记忆：推进契约的 forceEnd 只给快照，放弃时记站点用 */
    private AtomFailMemory fails;
    /** 调试：本 tick BREAK 要的格与是否按住左键（没走到 BREAK 为 −1 / false） */
    private int traceWant=-1;
    private boolean traceHeld;
    /** 远处的回程由技能发起，单测可省略移动端口。 */
    private io.github.noncontextual.playerecho.brain.skill.command.NavPort nav;
    public ShulkerRestock nav(io.github.noncontextual.playerecho.brain.skill.command.NavPort n) { nav=n; return this; }
    /** This job is given up: the host retires only its durable record and remembers the failed site. */
    public record Abandon(String reason,Vec3 site) {}
    public ShulkerRestock(BooleanSupplier handsFree,double recoverRange,int abandonPatience) {
        this(handsFree,recoverRange,abandonPatience,PickupRequests.get());
    }
    public ShulkerRestock(BooleanSupplier handsFree,double recoverRange,int abandonPatience,PickupRequests.Params values) {
        this.handsFree=handsFree; this.recoverRange=recoverRange; this.abandonPatience=abandonPatience; this.values=java.util.Objects.requireNonNull(values,"values");
    }
    public String id() { return "shulkerRestock"; }
    @Override public Need serves() { return Need.SUPPLY; }
    public Set<Purpose> purposes() { return Set.of(); }
    public boolean ready(SkillContext c) { return true; }
    public double suitability(SkillContext c) { return 1; }
    public Range effectiveRange(SkillContext c) { return new Range(0,0); }
    public boolean countsForNear() { return false; }
    public SkillRun start(SkillContext c) { throw new UnsupportedOperationException("mounted"); }
    public Interruptibility interruptibility(SkillRun r) { return Interruptibility.ANY; }
    public boolean active() { return active; }
    /** 被门控挂起：本 tick 不再跑，active / returning 只在 tick 里维护，必须清掉，否则补药等依赖它的技能永远判"手占着"；阶段与盒子进度保留 */
    @Override public void suspend(SkillRun r, SkillContext c) { active=false; returning=null; drop=null; }
    public boolean working() { return phase!=IDLE; }
    /** 正在用地图里现成的箱子补给（宿主按它给箱子的视图，不按补给记录） */
    public boolean mapTrip() { return map && phase!=IDLE; }
    /** 用现成箱子的距离上限：交战中 6 格，否则 16 格（作者 11-16） */
    public static double mapRange(boolean combat) { return combat ? MAP_COMBAT_RANGE : MAP_RANGE; }
    /**
     * 推进契约判卡死 / 换需要放弃：放盒到敲盒之间 = 这一趟失败（站点记进失败记忆，宿主只把这一个任务标放弃，盒子与身份留在原地）。
     * 改前一律 finish：宿主下一 tick 又从持久任务把它恢复到 OPEN，开 → 敲 → 100 tick 判卡死 → 再恢复，无限循环（11-05 实机 Wraith 挖不掉盒子）。
     * 捡盒阶段照旧只结束这一下（盒子在地上，宿主按掉落物恢复接着捡）
     */
    @Override public void forceEnd(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        if (phase==IDLE) return;
        if (phase==PICKUP) { finish(s.tick); return; }
        abandon(s.tick,"stall:"+PHASES[phase],fails);
    }
    /** 推进契约的自报进度：阶段与单号（换一个阶段 = 一步） */
    @Override public long progress() { return (long) generation << 8 | phase & 0xff; }
    public int source() { return source; }
    public int destination() { return dest; }
    public int resource() { return resource; }
    public int generation() { return generation; }
    public int phase() { return phase; }
    public Vec3 site() { return site; }
    public Vec3 returning() { return returning; }
    /** Only the supply operation crosses a same-body world boundary; input grants and other skills do not. */
    public record Checkpoint(int phase,int source,int destination,int resource,int generation,Vec3 site,Vec3 approach,
                             long started,long sent,long next,long quietUntil,long unavailableAt) {}
    public Checkpoint checkpoint() {
        // 现成箱子的一趟不跨世界带走：地上没有自己的东西，换了世界从头扫
        if (map) return new Checkpoint(IDLE,-1,-1,-1,generation,null,null,started,sent,next,quietUntil,-1);
        return new Checkpoint(phase,source,dest,resource,generation,site,approach,started,sent,next,quietUntil,unavailableAt);
    }
    public void restore(Checkpoint saved) {
        phase=saved.phase(); source=saved.source(); dest=saved.destination(); resource=saved.resource(); generation=saved.generation();
        site=saved.site(); approach=saved.approach(); started=saved.started(); sent=saved.sent(); next=saved.next();
        quietUntil=saved.quietUntil(); unavailableAt=saved.unavailableAt(); active=false; returning=null; awaySince=-1; txn=null; pickup=null; drop=null;
        breakTicks=0; toolTried=false; map=false; mapStand=null;
    }
    private void finish(long now) { droppedThisTrip=false; txn=null; pickup=null; drop=null; phase=IDLE; active=false; site=null; unavailableAt=-1; awaySince=-1; breakTicks=0; toolTried=false; next=now+100; map=false; mapStand=null; }
    /** Taken once by the host (ShulkerProbe), which marks only this job abandoned and records the failed site. */
    public Abandon takeAbandon() { var a=abandoned; abandoned=null; return a; }
    private void abandon(long now,String reason,AtomFailMemory fails) { failSite(fails,site,now); abandoned=new Abandon(reason,site); finish(now); }
    /**
     * 一趟补给取回一组、多占一格。只剩预留空间（Snapshot.InventoryView.RESERVE）时不再开盒补。
     * 宿主扫描（ShulkerProbe）与可行性同一个判断
     */
    public static boolean roomForTrip(int freeMain) { return freeMain>Snapshot.InventoryView.RESERVE; }
    /** 背包至少有 1 格空位，或满包但存在可腾出的低价值非刚需物（放盒或开盒前腾格即可取物） */
    boolean canMakeRoom(Snapshot s) { return s.inv.freeMain()>=1 || values.dropFor(s,"BOX")>=0; }
    /** Unknown distances (NaN) are not evidence of being far. */
    public static boolean recoverable(double boxDistance,double leaderToBox,double range) {
        return !(boxDistance>range) && !(leaderToBox>range);
    }
    public static boolean abandonDue(long awaySince,long now,int patience) { return awaySince>=0 && now-awaySince>patience; }
    public void park(long now) { finish(now); next=now+20; }
    /**
     * H3 站点失败记忆：AtomFailMemory(RESTOCK_SITE, 盒位格 Moves.pack) 记录口径，DEADLINE 作半衰期、前提 0（backoff_audit_1207 §6.9 a44：同一站点再失败等待翻倍）；
     * fails 为 null（单测）时不记不查
     */
    public static long siteKey(Vec3 site) { return Moves.pack((int)Math.floor(site.x()),(int)Math.floor(site.y()),(int)Math.floor(site.z())); }
    public static void failSite(AtomFailMemory fails,Vec3 site,long now) { if(fails!=null && site!=null) fails.record(AtomFailMemory.Kind.RESTOCK_SITE,siteKey(site),0,(int)now,DEADLINE); }
    public static boolean siteFailed(AtomFailMemory fails,Vec3 site,long now) { return fails!=null && site!=null && !fails.worth(AtomFailMemory.Kind.RESTOCK_SITE,siteKey(site),0,(int)now,AtomFailMemory.RETRY_COST); }
    /**
     * 别的玩家（友军、首领）够得着这一格掉落的盒子吗：原版玩家每 tick 捡 碰撞箱外扩 (1, 0.5, 1) 内的掉落物（半宽 0.3 → 中心外 1.3 格）；
     * 敲掉的盒子从格心 ±0.25 弹出、10 tick 捡取延迟里再漂 ≤ 0.6 格、自身半宽 0.125 → 离格心 ≤ 0.975。两者相加 2.275，取 2.3（按轴量）。
     * 竖直：掉落物落在本格地面，另一个玩家脚在 [格 − 2.5, 格 + 1.5) 内算够得着。11-06 ac_flight_supply_mixed：盒子放在首领脚边对角格，首领先捡走 = 这趟补给丢失（C6）
     */
    static final double OTHER_PICKUP_XZ = 2.3;
    public static boolean otherCanPick(int cellX, int cellY, int cellZ, double ox, double oy, double oz) {
        return Math.abs(ox - (cellX + .5)) < OTHER_PICKUP_XZ && Math.abs(oz - (cellZ + .5)) < OTHER_PICKUP_XZ && oy > cellY - 2.5 && oy < cellY + 1.5;
    }
    /** 放盒格的候选（相对脚下格）：先脚边一圈，再隔一格的一圈（都在原版触及 4.5 格内）；人会把盒子放在自己这边、不放在队友脚边 */
    public static final int[][] SITE_OFFSETS = {{1,0},{-1,0},{0,1},{0,-1},{1,1},{-1,1},{1,-1},{-1,-1},
            {2,0},{-2,0},{0,2},{0,-2},{2,1},{2,-1},{-2,1},{-2,-1},{1,2},{-1,2},{1,-2},{-1,-2},{2,2},{-2,2},{2,-2},{-2,-2}};
    /** 候选里第一个放得下、别人够不着掉落的格；都被别人罩着时退回脚边一圈第一个放得下的（不因为挤在队伍里就永远不补）；都放不下为 −1 */
    public static int pickSite(java.util.function.IntPredicate placeable, java.util.function.IntPredicate othersReach) {
        for (int i = 0; i < SITE_OFFSETS.length; i++) if (placeable.test(i) && !othersReach.test(i)) return i;
        for (int i = 0; i < 8; i++) if (placeable.test(i)) return i;
        return -1;
    }
    /** 本趟掉落的盒子：看得见的 BOX 掉落物里离盒位 DROP_REACH 内、离盒位最近的一个；没有为 null */
    static Snapshot.ItemView boxItem(Snapshot s,Vec3 site,boolean ender) {
        Snapshot.ItemView best=null; double bestD=Double.POSITIVE_INFINITY;
        double cx=site.x()+.5, cy=site.y()+.5, cz=site.z()+.5;
        for(var it:s.items) {
            if(ender ? !"minecraft:ender_chest".equals(it.item) : !"BOX".equals(it.kind)) continue;
            double dx=it.pos.x()-cx, dy=it.pos.y()-cy, dz=it.pos.z()-cz;
            if(Math.abs(dx)>DROP_REACH+.5 || Math.abs(dy)>DROP_REACH+.5 || Math.abs(dz)>DROP_REACH+.5) continue;
            double d=dx*dx+dy*dy+dz*dz; if(d<bestD) {bestD=d;best=it;}
        }
        return best;
    }

    /** 补给手段安不安全（不看要不要补给）：刚挨打，或看得见的敌人 / 当前目标在 SAFE_RANGE 格内。PickupNeeded 用同一条 */
    public static boolean threatened(Snapshot s) {
        if (s.self.freshHit) return true;
        Snapshot.EnemyView t=s.target();
        for (Snapshot.EnemyView e:s.targets) if (e.located() && e.dist<=SAFE_RANGE) return true;
        return false;
    }
    /**
     * 补给只被近敌 / 安静期挡着（RetreatGap 为补给拉开的前提）：没在跑一趟、本次扫描有缺的东西且身上有装着它的盒 / 末影箱（sources 非空：
     * 只有 wantedItemNearby 的捡东西、续隐身都不算）、有没失败过的落点、放得下补给许可、腾得出格。扫描之间 sources 为空，只在扫描 tick 成立
     */
    @Override public int holdTicks() { return SUPPLY_HOLD; }
    @Override public boolean gapWorth(SkillContext c) {
        Snapshot s=c.snap; var v=s.restock;
        if (phase!=IDLE || !(threatened(s) || s.tick<quietUntil)) return false;
        return v.allowed && choice(s)!=null && v.candidate!=null && canMakeRoom(s) && !siteFailed(c.fails,v.candidate,s.tick);
    }
    /** RetreatGap 为补给拉开的最近一 tick：宿主据此报 RestockView.clearing（上一 tick 还在拉开才算） */
    private long clearingAt=Long.MIN_VALUE/2;
    @Override public void markClearing(long now) { clearingAt=now; }
    public boolean clearing(long now) { return now-clearingAt<=1 && now>=clearingAt; }
    /** 交战中：补给的安全判断不成立（近处敌人、刚挨打后的安静期），或有交战目标 */
    private boolean combat(Snapshot s) { return threatened(s) || s.tick<quietUntil || s.target()!=null; }
    /** 这次取哪一种：残血时只取回血物（取什么是手段的内容，不是要不要补给） */
    private static Snapshot.RestockView.Source choice(Snapshot s) {
        return s.restock.sources.stream().filter(src->!s.hpLow || restorative(src.resource(),s)).findFirst().orElse(null);
    }
    /**
     * 可行性（只看手段，v3.1 §2.5、作者裁定①）：此刻安全（没有近处敌人、刚挨打后的安静期已过）；没在做时 = 身上有装着缺的东西的盒（本次扫描）、
     * 有没失败过的落点、站在地上手空着、没开着别的界面；在做时 = 盒子这一侧看得见、地形许可、没超出回收距离（超出 = 暂离，交回需要层，
     * 被挂起期间照样数耐心，见 {@link #skipped}）
     */
    @Override public boolean feasible(SkillContext c) {
        Snapshot s=c.snap; var v=s.restock;
        if (threatened(s) || s.tick<quietUntil) return false;
        if (phase!=IDLE && map) return !v.mapGone && handsFree(s) && !(v.mapDistance>MAP_RANGE);
        if (phase!=IDLE) return v.available && v.allowed && (v.ownedBox || handsFree(s)) && !(v.ownedBox && !recoverable(v.boxDistance,v.leaderToBox,recoverRange));
        boolean now=s.tick>=next && canMakeRoom(s) && handsFree(s) && !v.otherMenu && !s.descend.screenOpen && s.inv.cursorEmpty && s.self.onGround && !s.self.gliding
                && !s.self.inWater && !s.self.usingItem && s.inv.slotLock==0;
        return now && !groundFirst(s,c.habit,c.fails) && (mapReady(s,c.fails,c.habit) || v.allowed && choice(s)!=null && v.candidate!=null && !siteFailed(c.fails,v.candidate,s.tick));
    }
    /**
     * 现成箱子这一刻用得上：宿主报了一个（16 格内、开得了、旁边有站的格、有缺的东西），离得够近（交战中 6 格），残血时补的是回血物，这一格没失败过
     */
    boolean mapReady(Snapshot s,AtomFailMemory fails) { return mapReady(s,fails,null); }
    /** SA1210 §3：走过去的代价不高于自己放一趟（身上没有能放的时同一个数当「这次不补」的代价）；缺省平衡点 = MAP_RANGE 16 格 / 交战 MAP_COMBAT_RANGE 6 格（restock_gates_auto_1115 §四） */
    boolean mapReady(Snapshot s,AtomFailMemory fails,io.github.noncontextual.playerecho.brain.data.HabitView h) {
        var v=s.restock;
        return v.mapSite!=null && walkCost(v.mapDistance,combat(s),h)<=ownTripCost(h) && (!s.hpLow || restorative(v.mapResource,s)) && !siteFailed(fails,v.mapSite,s.tick);
    }
    /** 资源号 → 地上掉落物的种类（SnapshotBuilder.kind 口径），下标 = 资源号 0–16 */
    static final String[][] RESOURCE_KINDS={{"TOTEM"},{"APPLE","ENCHANTED_APPLE"},{"FOOD"},{"FIREWORK","FLIGHT_FIREWORK"},{"PEARL"},{"WIND","BREEZE_ROD"},{"INVIS_POTION"},
            {"BLOCKS"},{"FLIGHT_FIREWORK"},{"XP_BOTTLE"},{"POTION","INVIS_POTION"},{"ENCHANTED_APPLE"},{"APPLE"},{"BOX"},{"TNT_CART"},{"RAIL"},{"ARROW"}};
    /**
     * SA1210 §4 缺货先捡地上的：这次要补的种类（或装着它的潜影盒）地上看得见，走过去比这一趟（现成箱子取走过去的代价、否则自己放一趟）省 → 这次不开箱，
     * 交给 PickupNeeded（同属补给需要）去捡；只算 PickupNeeded 会捡的（缺、没在失败记忆里）
     */
    boolean groundFirst(Snapshot s,io.github.noncontextual.playerecho.brain.data.HabitView h,AtomFailMemory fails) {
        var v=s.restock; var src=choice(s);
        int res=mapReady(s,null,h) ? v.mapResource : src==null ? -1 : src.resource();
        if (res<0 || res>=RESOURCE_KINDS.length || s.items.isEmpty()) return false;
        double trip=mapReady(s,null,h) ? walkCost(v.mapDistance,combat(s),h) : ownTripCost(h);
        for (var it:s.items) {
            boolean match=false;
            for (String k:RESOURCE_KINDS[res]) if (k.equals(it.kind) || "BOX".equals(it.kind) && it.contents.contains(k)) match=true;
            if (match && values.neededItem(s,it) && (fails==null || fails.worth(AtomFailMemory.Kind.PICKUP,it.id,AtomFailMemory.cell(it.pos),(int)s.tick,AtomFailMemory.RETRY_COST))
                    && walkCost(Math.hypot(it.pos.x()-s.self.pos.x(),it.pos.z()-s.self.pos.z()),combat(s),h)<trip) return true;
        }
        return false;
    }
    /** 习惯数值；没有习惯（单测）取 defaults.json 的内置值 */
    static double hv(io.github.noncontextual.playerecho.brain.data.HabitView h,String key) { return h==null ? HabitNumbers.builtInDefault(key) : h.required(key); }
    /** 走 d 格去现成箱子的代价（tick）：交战中乘 supply.combatWalk */
    static double walkCost(double d,boolean combat,io.github.noncontextual.playerecho.brain.data.HabitView h) {
        return d*hv(h,"supply.walkTicks")*(combat ? hv(h,"supply.combatWalk") : 1);
    }
    /** 自己放一趟的代价（tick）：supply.ownTripTicks ×（1 + (2 − tier.reaction) / 6），档 2 = 原值 */
    static double ownTripCost(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        double tier=Math.max(0,Math.min(3,hv(h,"tier.reaction")));
        return hv(h,"supply.ownTripTicks")*(1+(2-tier)/6);
    }
    /**
     * SA1210 §3：取完以后自己放的末影箱留给别人的净值（&gt; 0 留）：附近队友 × supply.allyUse + 刚在这里交过战 × supply.returnGain
     * − 少一个末影箱的边际价值 + 省下的敲回时间 × supply.tickValue
     */
    double leaveWorth(Snapshot s,io.github.noncontextual.playerecho.brain.data.HabitView h) {
        int allies=0;
        for (Vec3 a:s.mace.allies()) if (Math.hypot(a.x()-s.self.pos.x(),a.z()-s.self.pos.z())<=LEAVE_RADIUS) allies++;
        double gain=allies*hv(h,"supply.allyUse")+(s.tick-lastThreat<=hv(h,"supply.fightWindow") ? hv(h,"supply.returnGain") : 0);
        double loss=ItemValue.dropLoss("ender_chest",s.inv.kindCount("ENDER_CHEST")+1,1);
        double saved=hv(h,"supply.breakTicks")*(breakLimit(h)/(double)BREAK_TICKS)*hv(h,"supply.tickValue");
        return gain-loss+saved;
    }
    /**
     * 仪态没管着手（主手、副手都是照常，Snapshot.mainHeld / offHeld）：管着手时不摆盒（作者 11-08）；盒子已经放下的照旧开盒、敲回、捡回。
     * 新摆盒须同时允许放置和挖掘回收；已摆盒按挖掘权限回收（v.allowed，按编队）
     */
    static boolean handsFree(Snapshot s) {
        return !s.mainHeld() && !s.offHeld();
    }

    /** 安静期 / 下一单的冷却由自己报，需要层按它重问（M1-c） */
    @Override public long feasibleAgainAt(SkillContext c) {
        Snapshot s=c.snap;
        if (threatened(s)) return -1;
        long at=s.tick<quietUntil ? quietUntil : -1;
        if (phase==IDLE && s.tick<next) at=Math.max(at,next);
        return phase==IDLE ? onScan(at,s.restock.nextScan,s.tick) : at;
    }
    /**
     * 没在做时盒与落点只在扫描 tick 才有（ShulkerProbe 每 20 tick 扫一次）：「何时再问」落到不早于 at 的第一个扫描 tick。
     * 按固定冷却 20 tick 缓存会和扫描错开相位锁住——续隐身让 supplyDue 一直成立、局面键不变，_________ 爆图腾后盒里有 8 个图腾，
     * 每次重问都在扫描前 4 tick、扫描那一 tick 落在缓存里，600 tick 一趟都没开（AC-TOTEM-RESERVE-2，11-08 逐挂载追查）
     */
    static long onScan(long at,long nextScan,long now) {
        if (nextScan<=now) return at;
        if (at<=nextScan) return nextScan;
        return nextScan+(at-nextScan+SCAN-1)/SCAN*SCAN;
    }
    /** ShulkerProbe 的扫描间隔 */
    public static final int SCAN=20;
    /** 续做（v3.1 §2.6 ②背包事务）：自己的盒子 / 取镐的背包界面开着时跑到关上；其余不续做，被挂起保留阶段，补给需要回来接着做 */
    @Override public Continuation continues(SkillContext c) { return ownMenu(c.snap) ? Continuation.COMMITMENT : Continuation.NONE; }
    /**
     * 被门控挂起的每一 tick（不提交意图）：记威胁的安静期、不可观察时段不算截止、交互截止与暂离耐心照数（改前挂起期间不数，回到补给才判）；
     * 宿主报收回了（recovered 只报一 tick）就结束这一趟
     */
    @Override public void skipped(SkillContext c) {
        Snapshot s=c.snap; var v=s.restock;
        if (c.fails!=null) fails=c.fails;
        if (threatened(s)) { quietUntil=s.tick+QUIET; lastThreat=s.tick; }
        if (phase==IDLE) return;
        if (phase==PICKUP && v.recovered) { finish(s.tick); return; }
        // 交战期间不数截止与暂离耐心（作者 11-15「脱战了再挖回」）：放下的盒子 / 末影箱留在原地，脱战后补给需要回来接着开、敲回；改前 600 tick 一到就放弃，盒子丢在地上
        if (!v.available || combat(s)) { if (unavailableAt<0) unavailableAt=s.tick; return; }
        if (unavailableAt>=0) {started+=s.tick-unavailableAt;unavailableAt=-1;}
        if (s.tick-started>DEADLINE) { abandon(s.tick,"timeout:"+phase,c.fails); return; }
        if (map && (v.mapGone || v.mapDistance>MAP_RANGE)) { finishMap(s.tick); return; }
        if (v.ownedBox && !recoverable(v.boxDistance,v.leaderToBox,recoverRange)) {
            if (awaySince<0) awaySince=s.tick;
            if (abandonDue(awaySince,s.tick,abandonPatience)) abandon(s.tick,"away",c.fails);
        } else awaySince=-1;
    }
    /** 敲盒耐心：BREAK_TICKS ×（1 + (3 − tier.reaction) / 3）——档 3 120、档 0 240 tick（徒手敲潜影盒 60 tick，带镐 10 tick 内） */
    static int breakLimit(io.github.noncontextual.playerecho.brain.data.HabitView h) {
        double tier=Math.max(0,Math.min(3,h==null ? 2 : h.required("tier.reaction")));
        return (int)Math.round(BREAK_TICKS*(1+(3-tier)/3));
    }

    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        traceWant=-1; traceHeld=false;
        if (c.fails!=null) fails=c.fails;
        Status st=step(r,c,out);
        trace(c.snap);
        return st;
    }

    private Status step(SkillRun r, SkillContext c, IntentSink out) {
        Snapshot s=c.snap; var v=s.restock; active=false; returning=null;
        if(phase==PICKUP && v.recovered) {finish(s.tick);return Status.SUCCESS;}
        var choice=choice(s);
        boolean threat=threatened(s);
        if(threat) { quietUntil=s.tick+QUIET; lastThreat=s.tick; }
        if(phase!=IDLE && !v.available) {
            if(unavailableAt<0) unavailableAt=s.tick;
            return Status.RUNNING;
        }
        if(unavailableAt>=0) {started+=s.tick-unavailableAt;unavailableAt=-1;}
        // 只看手段（M5-S）：残血先回血（改前 healFirst）、交战 / 逃生让路（改前 target / ESCAPE 自判）都归需要层；这里只剩此刻做不做得了
        boolean calm=handsFree.getAsBoolean() && !s.self.gliding && !s.self.inWater && !s.self.usingItem
                && !threat && s.inv.slotLock==0 && s.tick>=quietUntil;
        boolean safe=calm && s.self.onGround;
        if (phase!=IDLE && s.tick-started>DEADLINE) {
            // The whole interaction ran out: this stage failed. Give the job up (box stays, identity kept) instead of looping back to BREAK.
            if (ownMenu(s)) close(r,out);
            abandon(s.tick,"timeout:"+phase,c.fails);
            return Status.FAILURE;
        }
        // 现成箱子优先（作者 11-16「补给优先用地图里现成的」）：距离内就走过去开，不自己放
        boolean ground=phase==IDLE && groundFirst(s,c.habit,c.fails);
        if (phase==IDLE && !ground && safe && chosen(c) && s.tick>=next && !s.descend.screenOpen && s.inv.cursorEmpty && !v.otherMenu && mapReady(s,c.fails,c.habit)) {
            map=true; site=v.mapSite; mapStand=v.mapStand; resource=v.mapResource; source=dest=-1; approach=s.self.pos; generation++;
            started=s.tick; sent=Long.MIN_VALUE/2; phase=OPEN; breakTicks=0; toolTried=false;
        }
        if (map) return stepMap(r,c,out,calm,safe);
        if (phase!=IDLE && v.ownedBox && !recoverable(v.boxDistance,v.leaderToBox,recoverRange)) {
            // Away: the command layer keeps the body (no returning); past the unit's patience only this job is abandoned.
            if (ownMenu(s)) close(r,out);
            if (awaySince<0) awaySince=s.tick;
            if (abandonDue(awaySince,s.tick,abandonPatience)) { abandon(s.tick,"away",c.fails); return Status.FAILURE; }
            return Status.RUNNING;
        }
        awaySince=-1;
        if(calm && v.allowed && !v.otherMenu && phase!=IDLE && v.ownedBox && !v.near && approach!=null) {
            if(ownMenu(s)) close(r,out);
            else {active=true; returning=approach; if(nav!=null) nav.walk(r,approach);}
            return Status.RUNNING;
        }
        // PICKUP 不要求盒位在触及内：掉落的盒子可能滚出去，走过去捡（H4）；离太远由上面的回收前提管
        if (!safe || !v.allowed || v.otherMenu || !v.near && phase!=PICKUP || !v.ownedBox && phase<OPEN && !handsFree(s)) {
            if (phase!=IDLE && ownMenu(s)) close(r,out);
            // 丢到一半被打断：回来按背包实况重判（丢出去了就不满），不让旧原子超时把整趟判成 full
            drop=null;
            // 取镐被打断：放下这一笔，回来按背包实况再取
            if (phase==BREAK && txn!=null) { txn=null; toolTried=false; }
            // Eating while still aiming at our box otherwise reopens it instead of consuming the food.
            if(v.ownedBox && v.looseResource && restorative(resource,s) && !v.otherMenu && s.self.onGround && !threat && !s.self.usingItem)
                out.submit(Intent.of(r).put(Channel.SNEAK,true));
            if (phase!=IDLE && !v.ownedBox && phase<OPEN) finish(s.tick);
            return Status.RUNNING;
        }
        if (phase==IDLE) {
            // 做法只在被选为主技能时开始（M5-A，Snapshot.primary）
            if (ground || !chosen(c) || s.tick<next || s.descend.screenOpen || !s.inv.cursorEmpty || choice==null || v.candidate==null || siteFailed(c.fails,v.candidate,s.tick)) return Status.RUNNING;
            source=choice.slot(); dest=choice.destination(); resource=choice.resource(); site=v.candidate; approach=s.self.pos; generation++;
            started=s.tick; sent=Long.MIN_VALUE/2; phase=source<9 ? PLACE : FETCH; breakTicks=0; toolTried=false;
        }
        active=true;
        if (txn!=null && txn.finished()) {
            // FETCH 成功 → 放盒；开盒取物成功 → 敲盒。失败：FETCH 收工（下次再来），开盒按原节奏重点；BREAK 的取镐成没成都按快捷栏实况敲（这一趟不重取）
            boolean done=txn.result().done(); txn=null;
            if (phase==FETCH) { if (done) phase=PLACE; else { finish(s.tick); return Status.RUNNING; } }
            else if (phase==OPEN && done) {
                if (v.ender && leaveWorth(s,c.habit)>0) { abandoned=new Abandon(LEFT,site); finish(s.tick); return Status.SUCCESS; }
                phase=BREAK;
            }
        }
        if (phase==PLACE && v.ownedBox) phase=OPEN;
        if (phase==BREAK && !v.ownedBox) { phase=PICKUP; txn=null; }
        if (phase==PICKUP && v.recovered) { finish(s.tick); return Status.SUCCESS; }
        if (phase==FETCH) {
            // 取盒走取物原子（hotbar_v2 §2：唯一的开背包换物入口）；落格是补给计划给的放盒格
            if (txn==null) {
                if (source<9 || source>35 || dest<0 || dest>8) { finish(s.tick); return Status.RUNNING; }
                txn=io.github.noncontextual.playerecho.brain.control.Fetch.of(source,dest,io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit),"box",null).borrow().txn();
            }
            out.submit(Intent.of(r).put(Channel.HOTBAR,txn));
        } else if (phase==OPEN && txn!=null) {
            // 低档 stepGap > 0：盒子开着、事务跨 tick，照旧重交占住通道
            out.submit(Intent.of(r).put(Channel.HOTBAR,txn).put(Channel.MOUSE_L,Button.RELEASE).put(Channel.MOUSE_R,Button.RELEASE));
        } else if (phase==PLACE && v.siteBlocked) {
            // 自己站在放盒格里放不下去：这一格记失败、这一趟收工，SCAN tick 后按此刻的位置重新选格（选址排除压着自己的格）
            abandon(s.tick,"siteBody",c.fails);
            next=s.tick+SCAN;
            return Status.FAILURE;
        } else if (phase==PLACE || phase==OPEN) {
            if (phase==OPEN) {
                int room=makeRoomBeforeOpen(r,s,out);
                if (room==HOLD) return Status.RUNNING;
                // 丢过一次还满（捡回来了）：这一趟不取了，直接敲回（SA1210 §1）
                if (room==NO_ROOM) { phase=BREAK; return Status.RUNNING; }
            }
            Vec3 aim=phase==PLACE ? v.supportAim : v.boxAim;
            if (aim==null) { finish(s.tick); return Status.RUNNING; }
            Intent action=Intent.of(r).put(Channel.LOOK,Aim.steady(aim)).put(Channel.HOTBAR,new HotbarSlot(dest));
            action.put(Channel.MOUSE_L,Button.RELEASE).put(Channel.MOUSE_R,(phase==PLACE ? v.canPlace && v.boxReady && v.prepared : v.canTouch) && s.tick-sent>=4 ? Button.CLICK : Button.RELEASE);
            if (action.get(Channel.MOUSE_R)==Button.CLICK) {
                sent=s.tick;
                // 开盒 → 取第一格本资源 → 关，同一 tick（容器事务跟着这一下右键；盒里没有就只开关）
                if (phase==OPEN) action.put(Channel.HOTBAR,txn=openTxn(s));
            }
            action.openBlock=phase==OPEN;
            out.submit(action);
        } else if (phase==BREAK) {
            if (v.boxAim==null) { finish(s.tick); return Status.RUNNING; }
            if (++breakTicks>breakLimit(c.habit)) {
                // 档位给的耐心内敲不掉：这一趟失败，站点记进失败记忆；盒子与身份留在原地（同交互超时），宿主不再把它恢复回来重敲
                abandon(s.tick,"break",c.fails);
                return Status.FAILURE;
            }
            // 快捷栏里没有比主背包里那把更快的（镐只在主背包）：先用玩家背包事务换进快捷栏，换完再敲（11-05 实机：Wraith 没拿镐、敲不掉盒子）
            // 取镐走取物原子，目标格只问 LoadoutPlan.target（hotbar_v2 §2）。同寻路挖掘的"先把对的工具拿到手"（MiningChoice.waitForTool）：
            // 没取成（被挤、没格）在等待上限内接着重取，到手前不按左键；原来只取一次，没取成就拿着手上的东西敲（作者 11-08「潜影盒我看也经常不拿镐子挖掉」）
            int fetchTicks=io.github.noncontextual.playerecho.brain.control.Fetch.ticks(c.habit);
            boolean waitTool=io.github.noncontextual.playerecho.brain.control.nav.MiningChoice.waitForTool(v.toolFrom>=9,breakTicks,fetchTicks);
            if (txn==null && waitTool && (c.fails==null || c.fails.worth(AtomFailMemory.Kind.INV,TOOL_KEY,toolPremise(s,v.toolFrom),(int)s.tick,AtomFailMemory.RETRY_COST))) {
                toolTried=true;
                var f=io.github.noncontextual.playerecho.brain.control.Fetch.toHotbar(s,v.toolFrom,"tool",c.habit,null);
                if (f!=null) txn=f.txn();
                else if (c.fails!=null) c.fails.record(AtomFailMemory.Kind.INV,TOOL_KEY,toolPremise(s,v.toolFrom),(int)s.tick,TOOL_RETRY);
            }
            if (txn!=null) out.submit(Intent.of(r).put(Channel.HOTBAR,txn).put(Channel.MOUSE_L,Button.RELEASE).put(Channel.MOUSE_R,Button.RELEASE));
            else {
                // 只用选中的那把敲：本 tick 开头选中的格不是要的工具（选格还没到、或被别的技能换走）就松左键、只要选格——原版换手会清掉挖掘进度，
                // 拿错的东西按住只会白敲。选格与左键在同一捆里，整捆授予（Arbiter），选格没批下来左键也不会按下
                int want=v.tool>=0 ? v.tool : dest;
                boolean hold=!waitTool && s.inv.selected==want && v.canTouch && !v.attackLocked;
                traceWant=want; traceHeld=hold;
                out.submit(Intent.of(r).put(Channel.LOOK,Aim.steady(v.boxAim)).put(Channel.HOTBAR,new HotbarSlot(want))
                        .put(Channel.MOUSE_L,hold ? Button.HOLD : Button.RELEASE).put(Channel.MOUSE_R,Button.RELEASE));
            }
        } else if (phase==PICKUP) {
            if (drop!=null) {
                Object key=drop.tick(s);
                if (drop.result()==null) { holdForDrop(r,out,key,drop.aim()); return Status.RUNNING; }
                boolean dropped=drop.result().done(); drop=null;
                if (!dropped) { abandon(s.tick,"full",c.fails); return Status.FAILURE; }
                droppedThisTrip=true;
            }
            var item=boxItem(s,site,v.ender);
            if (pickup==null && item!=null) {
                // 末影箱叠回身上剩下的那一组（同标记同组件），不占新格
                if (full(s) && !v.ender) {
                    // 背包满（D6）：丢价值比盒子低、自己不缺的最便宜一组；没有能丢的就放弃这一趟
                    // SA1210 §1：背离盒子丢、一趟只丢一次；丢过又满（捡回来了）就把盒子留在地上，交给 PickupNeeded（盒里有缺的才捡）
                    int slot=values.dropFor(s,"BOX");
                    if (slot<0 || droppedThisTrip) { abandon(s.tick,"full",c.fails); return Status.FAILURE; }
                    drop=new DropAtom(slot,s.inv.mainKinds[slot],values.dropPatience(),null).prefer(awayAim(s,item.pos));
                    holdForDrop(r,out,drop.tick(s),drop.aim());
                    return Status.RUNNING;
                }
                // room 是掉落物扫描（10 tick 一次）时的旧值：刚丢出一组、背包已有空格时先按物品位置走，下次扫描后再交原子
                if (item.room>0) pickup=new PickupAtom(item.id,item.kind,(int)Math.round(values.pickupBase()+values.pickupPerBlock()*item.pos.sub(s.self.pos).length()),values.lostGrace(),null);
            }
            Vec3 to=pickup==null ? null : pickup.tick(s);
            // 原子结束（捡到由 probe 报 recovered；gone / full / timeout）→ 下 tick 重新看；自己的盒子不记 PICKUP 失败，整趟受 DEADLINE 管
            if (pickup!=null && pickup.result()!=null) pickup=null;
            // 还没看到掉落物：先往盒位走
            if (to==null) to=item!=null ? item.pos : new Vec3(site.x()+.5,s.self.pos.y(),site.z()+.5);
            double dx=to.x()-s.self.pos.x(), dz=to.z()-s.self.pos.z();
            // 远：寻路服务走过去（同回程、PickupNeeded）
            if (Math.hypot(dx,dz)>values.direct()) { returning=to; if(nav!=null) nav.walk(r,to); return Status.RUNNING; }
            out.submit(Intent.of(r).put(Channel.LOOK,Aim.steady(new Vec3(to.x(),s.self.eye.y(),to.z())))
                    .put(Channel.MOVE_PLANAR,new Move(Math.hypot(dx,dz)>.3 ? 1 : 0,0)));
        }
        if (phase!=PICKUP) out.submit(Intent.of(r).put(Channel.MOVE_PLANAR,new Move(0,0)));
        out.submit(Intent.of(r).put(Channel.JUMP,false).put(Channel.SPRINT,false).put(Channel.SNEAK,false));
        return Status.RUNNING;
    }
    /**
     * 现成箱子的一趟：走到站的格（寻路）→ 触及内看着箱子右键，同一下带容器事务取物（末影箱取到 kit 数，潜影盒每个缺的类一组；宿主给 takes）→ 事务完成就收工。
     * 不放、不敲、不捡。此刻做不了（手不空、在水里、滑翔……）或箱子没了：什么都没放下，这一趟直接收工；交战中整个技能被挂起，回来接着做（同现行补给）
     */
    private Status stepMap(SkillRun r,SkillContext c,IntentSink out,boolean calm,boolean safe) {
        Snapshot s=c.snap; var v=s.restock;
        if (v.mapGone || !calm || v.otherMenu) {
            if (ownMenu(s)) close(r,out);
            finishMap(s.tick);
            return Status.RUNNING;
        }
        active=true;
        if (txn!=null && txn.finished()) {
            boolean done=txn.result().done(); txn=null;
            if (done) { finish(s.tick); return Status.SUCCESS; }
        }
        if (!v.near && txn==null) {
            if (s.tick-started>MAP_WALK) { abandon(s.tick,"mapWalk",c.fails); return Status.FAILURE; }
            Vec3 to=mapStand!=null ? mapStand : site;
            returning=to; if(nav!=null) nav.walk(r,to);
            return Status.RUNNING;
        }
        if (txn!=null) out.submit(Intent.of(r).put(Channel.HOTBAR,txn).put(Channel.MOUSE_L,Button.RELEASE).put(Channel.MOUSE_R,Button.RELEASE));
        else if (safe && v.boxAim!=null) {
            int room=makeRoomBeforeOpen(r,s,out);
            if (room==HOLD) return Status.RUNNING;
            if (room==NO_ROOM) { finishMap(s.tick); return Status.RUNNING; }
            Intent action=Intent.of(r).put(Channel.LOOK,Aim.steady(v.boxAim)).put(Channel.MOUSE_L,Button.RELEASE)
                    .put(Channel.MOUSE_R,v.canTouch && s.tick-sent>=4 ? Button.CLICK : Button.RELEASE);
            if (action.get(Channel.MOUSE_R)==Button.CLICK) {
                sent=s.tick;
                action.put(Channel.HOTBAR,txn=openTxn(s));
            }
            action.openBlock=true;
            out.submit(action);
        }
        out.submit(Intent.of(r).put(Channel.MOVE_PLANAR,new Move(0,0)));
        out.submit(Intent.of(r).put(Channel.JUMP,false).put(Channel.SPRINT,false).put(Channel.SNEAK,false));
        return Status.RUNNING;
    }
    /** 现成箱子的一趟收工：没放下东西，20 tick 后可以再扫（不按自己放的那一趟 100 tick 冷却） */
    private void finishMap(long now) { finish(now); next=now+20; }
    /** {@link #makeRoomBeforeOpen} 的结果：接着开 / 在丢、这 tick 别的不做 / 腾不出格、这一趟不取了 */
    static final int GO=0, HOLD=1, NO_ROOM=2;
    /** 放弃记录的原因：取完把自己放的末影箱留在原地（SA1210 §3），宿主去掉方块标记，站点不记失败 */
    public static final String LEFT="left";
    /**
     * 开箱前满包（SA1210 §1）：容器有空格 → 存一组进去（开箱事务里，{@link #openTxn}），这里不动；容器也满 → 背离箱子平视丢一组最便宜的非刚需，
     * 一趟最多丢一次（丢过还满 = 捡回来了，NO_ROOM）；没有能腾的 NO_ROOM。存放一趟不腾格
     */
    private int makeRoomBeforeOpen(SkillRun r,Snapshot s,IntentSink out) {
        if (drop!=null) {
            Object key=drop.tick(s);
            if (drop.result()==null) { holdForDrop(r,out,key,drop.aim()); return HOLD; }
            if (drop.result().done()) droppedThisTrip=true;
            drop=null;
            return GO;
        }
        if (resource==STASH || !full(s)) return GO;
        int slot=values.dropFor(s,takeKind());
        if (slot<0) return NO_ROOM;
        if (s.restock.containerRoom>0) return GO;
        if (droppedThisTrip) return NO_ROOM;
        drop=new DropAtom(slot,s.inv.mainKinds[slot],values.dropPatience(),null).prefer(awayAim(s,s.restock.boxAim));
        holdForDrop(r,out,drop.tick(s),drop.aim());
        return HOLD;
    }
    /** 开箱要取的那一类（腾格时与丢掉的那组比边际值，SA1210 §9） */
    private String takeKind() { return resource>=0 && resource<RESOURCE_KINDS.length ? RESOURCE_KINDS[resource][0] : "BOX"; }
    /** 背离箱子、略抬头的瞄点：原版 Ctrl-Q 初速约 0.3 格 / tick，平视落点约 3 格外，在原版拾取范围（中心外 1.3 格）之外 */
    static Aim awayAim(Snapshot s,Vec3 box) {
        double dx=box==null ? -Math.sin(Math.toRadians(s.self.yaw)) : s.self.pos.x()-box.x(), dz=box==null ? Math.cos(Math.toRadians(s.self.yaw)) : s.self.pos.z()-box.z();
        double len=Math.hypot(dx,dz);
        if (len<1e-3) { dx=1; dz=0; len=1; }
        return Aim.steady(s.self.eye.add(new Vec3(dx/len*3,.3,dz/len*3)));
    }
    /**
     * 开箱那一下右键带的容器事务（SA1210 §1、§4）：满包且容器有空格时先存最便宜的一组非刚需，再取（宿主给 takes，没有就取第一格本资源）；
     * 存放一趟只存宿主给的 deposits（多出 kit 数的组，按容器空格截断）
     */
    InvTxn openTxn(Snapshot s) {
        var v=s.restock; var ops=new java.util.ArrayList<InvOp>();
        if (resource==STASH) {
            for (int slot:v.deposits) ops.add(InvOp.depositToContainer(slot));
            return InvTxn.container(ops.toArray(new InvOp[0]));
        }
        if (full(s) && v.containerRoom>0) { int slot=values.dropFor(s,takeKind()); if (slot>=0) ops.add(InvOp.depositToContainer(slot)); }
        if (v.takes.isEmpty()) ops.add(InvOp.takeShulkerResource(resource)); else ops.addAll(v.takes);
        return InvTxn.container(ops.toArray(new InvOp[0]));
    }
    /** 背包 36 格没有空格（盒子不叠，有空格就塞得下） */
    static boolean full(Snapshot s) { for(int i=0;i<36;i++) if(s.inv.mainCounts[i]<=0) return false; return true; }
    private static void holdForDrop(SkillRun r,IntentSink out,Object key,Aim aim) {
        Intent hold=Intent.of(r).put(Channel.MOVE_PLANAR,new Move(0,0)).put(Channel.JUMP,false).put(Channel.SPRINT,false).put(Channel.SNEAK,false);
        if (key!=null) hold.put(Channel.HOTBAR,key);
        if (aim!=null) hold.put(Channel.LOOK,aim);
        out.submit(hold);
    }
    static boolean restorative(int resource,Snapshot s) { return resource==1 || resource==ENDER_GAPPLE || resource==ENDER_GOLDEN || resource==2 && s.self.food<20; }
    /** 开着的是自己的界面：自己的盒子菜单，或取盒 / 取镐的玩家背包事务开着的背包 */
    private boolean ownMenu(Snapshot s) {
        return s.restock.menuOwned || (phase==FETCH || phase==BREAK && txn!=null) && !s.restock.otherMenu && s.descend.screenOpen;
    }
    private static void close(SkillRun r,IntentSink out) {
        Intent intent=Intent.of(r).put(Channel.HOTBAR,InvOp.CLOSE);
        intent.band(Band.REFLEX).subPriority(100);
        out.submit(intent);
    }

    private void trace(io.github.noncontextual.playerecho.brain.core.Snapshot s) {
        var d=debug;
        if(d==null)return;
        var v=s.restock;
        // BREAK：want = 本 tick 要的格、held = 本 tick 按没按左键（只在 selected == want 时按）、toolFrom = 主背包里要取上快捷栏的工具
        if(phase!=loggedPhase||phase==BREAK&&(s.tick%10==0||traceHeld!=loggedHeld)) {
            d.accept("phase="+PHASES[Math.max(0,Math.min(phase,PHASES.length-1))]+" site="+site+" owned="+v.ownedBox+" canTouch="+v.canTouch+" attackLocked="+v.attackLocked
                    +" tool="+v.tool+" want="+traceWant+" held="+traceHeld+" toolFrom="+v.toolFrom+" txn="+(txn!=null)+" breakTicks="+breakTicks
                    +" dest="+dest+" selected="+s.inv.selected+" recovered="+v.recovered+" resource="+resource);
            loggedPhase=phase; loggedHeld=traceHeld;
        }
    }
}
