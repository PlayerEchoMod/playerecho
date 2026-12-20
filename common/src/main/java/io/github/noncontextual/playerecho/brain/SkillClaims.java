package io.github.noncontextual.playerecho.brain;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Snapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 技能资源声明（design/x1_registry_n3.md §2 / §3 / §4 第 2 步）：注册表每一条在每一列的 claims（开始时要空闲的资源）、各技能的 holds 来源
 * （哪个现有的 active / busy / holding 方法表示它此刻占着哪些资源）、when（门里的非资源部分）、物品前提。
 * <p>
 * 门（X1 第 3+5 步起接到行为上，design §8）= 没被打断表挂起 ∧ always ∧（已在跑 ∨ claims 里每个资源别的技能实例与宿主事实都不持有 ∧ when）；
 * 打断表（interrupts.json）的抢占方开始时不看被抢方的占用。运行时有状态的那一份在 {@link SkillGates}。改前手写门的逐字转写（legacy 列）与新旧门对照 legacy_migration S0 删。
 * 表写成文本（{@link #TABLE}），单测读同一份；表达式只有 ! && || 括号、事实名与 true / false，求值短路顺序同 Java。
 * 事实（{@link Fact}）= 宿主每 tick 能读到的一个布尔：占用来源（holds 表里出现的）或非资源条件。
 */
public final class SkillClaims {
    private SkillClaims() {}

    /** 资源（§2.1） */
    public enum Resource { HANDS, INVENTORY, LEGS, LOOK, CARRIER }

    /** 门读的事实；source = 宿主里对应的读法（运行时对照按它取值） */
    public enum Fact {
        /** 宿主的取物请求在做（HostFetch：寻路方块 / 挖掘工具 / 仪式盾，hotbar_v2 §2；名字沿用 4r 背包快取时的） */
        BACKPACK("HostFetch.of(p).busy()"),
        /** 进食占身体（手 / 腿 / 视角）：在吃且不是边走边吃 */
        SUSTAIN("sustain.active(tick) && !Sustain.walkEat(travelling, snap)"),
        /**
         * 边走边吃（作者 11-06 晚）：在吃，且命令赶路（跟随 / 移动到 / 归队）这一 tick 或上一 tick 动过腿、没有交战目标（只自卫的目标也算交战）——
         * 进食只占手，腿 / 视角留给赶路，不挂起赶路（handoff 行）
         */
        EAT_WALK("sustain.active(tick) && Sustain.walkEat(travelling, snap)"),
        /** 无参版本：门关掉的 tick 停在旧值（research §2.2）；对照穷举时与 SUSTAIN 取同值 */
        SUSTAIN_RAW("sustain.active()"),
        /** 进食在做且是回血（不是解饿、不是满血补吸收）：「回血抢占药 / 隐身…」这类需要对需要的行只在回血时生效 */
        SUSTAIN_HEAL("sustain.healing(tick)"),
        /** 解饿在等手（R6-7 后续）：feed 门成立、身上有吃的、还没开吃。背包普通整理此时不开始，取食物的那笔背包事务不和整理抢（r6a2 整理与取食物来回换同两格） */
        EAT_PENDING("Sustain.feedPending(snap, eat)"),
        RETREAT("retreat.active(tick)"),
        RESTOCK("restock.active()"),
        RESTOCK_WORKING("restock.working()"),
        INVIS("invisibility.active(tick)"),
        BUFF("buff.active(tick) || buffHeal.active(tick)"),
        HEAL_PENDING("buffHeal.healPending(tick)"),
        MEND("mend.active(tick)"),
        PICKUP("pickup.active()"),
        BOW("bow.holding(tick)"),
        /** W3 I6 */
        LIFT("mace.lift.holdsBody()"),
        LIFT_ACTIVE("mace.lift.active()"),
        LIFT_LAUNCHING("mace.lift.launching()"),
        LIFT_ROUTING("mace.lift.routing()"),
        CROSSING_LANDING_SAFE("mace.lift.crossingLandingSafe(snap)"),
        LIFT_REVOKED("mace.lift.revoked()"),
        /** 跟随飞行换回胸甲后的下落、推演落点还安全（FollowLift.cutFalling，11-17）：空中恢复不开始 */
        LIFT_CUT("mace.lift.cutFalling()"),
        DESCEND("descend.active()"),
        DESCEND_VOID("descend.voidActive()"),
        DESCEND_RESCUE("descend.rescuing()"),
        ESCAPE("escape.busy()"),
        ESCAPE_WIND_LAUNCH("escape.windLaunching()"),
        PEARL("pearlEscape.active()"),
        SLOT("mace.slot.busy()"),
        SLOT_PREPARING("mace.slot.preparing()"),
        MACE_WEB("maceDefence.web().busy()"),
        SLOT_GROUND("mace.slot.ground()"),
        SLOT_APPROACH("mace.slot.approach()"),
        /** B3-2b（movement_fit_o11 §2.8）：追敌中 M0 选的赶路手段此刻起得了手、目标不在攻击距离 */
        CHASE_CARRY("mace.lift.chaseCarries(snap, habit)"),
        RECOVERY("mace.recovery.active()"),
        LOADOUT("mace.loadout.active()"),
        WEB("webEscape.busy()"),
        DOUSE("douse.busy()"),
        /** 换图腾在做（打断表 event 用：图腾没有占用来源） */
        TOTEM("totem.swapping(tick)"),
        CARRIES("MacePack.physicalCarries"),
        ON_GROUND("snap.self.onGround"),
        GLIDING("snap.self.gliding"),
        HAS_TARGET("u.target != null"),
        VOID_FALL("snap.descend.voidFall"),
        GLIDE_VOID("snap.descend.glideVoid"),
        AIR_ENTRY("snap.lift.airEntry"),
        RESCUE_NEEDED("Descend.rescueNeeded(snap)"),
        CONT_ACTIVE("continuation.active()"),
        CONT_AIR("continuation.from(AIR)"),
        CONT_FOLLOW("continuation.from(FOLLOW)"),
        CONT_DIRECT("continuation.from(DIRECT)"),
        TAKEOVER("continuation.takeoverPending()"),
        LEDGER("continuation.ledgerPending()"),
        /** 敌压逃生：当前需要是避险 ∧ 情境 pressed（fix-designs C3；M5-A 起读需要层，名字留着：表里的 when 与对照转写都写它） */
        ESCAPE_SIT("SituationTags.pressedAvoid(snap)"),
        /** 锤列两个 Engage 挂载的分流键：续做（锤宏在跑 / 空战接续在飞）中保留开始时的 ESCAPE_SIT，否则 = ESCAPE_SIT（fix-designs C4，FlightMountGate.Sit） */
        SLOT_SIT("slotSit.of(FlightMountGate.continuing(continuation, mace.slot.busy()), ESCAPE_SIT)"),
        ROUTE_FOLLOW("routeSender(FOLLOW)"),
        ROUTE_DESCEND("routeSender(DESCEND)"),
        ELYTRA_NET("ElytraNet.active(p)"),
        /** 指令技能赶路（legacy_migration S1：跟随、命令走路是腿的正式持有者）：这一 tick 或上一 tick 动过腿 */
        FOLLOWING("follow.moving(tick)"),
        MOVING_TO("moveTo.moving(tick)"),
        REGROUPING("regroup.moving(tick)"),
        /** 载体车道出门（S2a）：这一 tick 出过门（leftPortalAt == now；本 tick 才置） */
        PORTAL_EXIT("u.leavingPortal(now)"),
        /** 打法挂载（S2b：打法是腿的正式持有者）：这一 tick 或上一 tick 有打法在共用接近原子的非交战阶段（走 / 故意站着） */
        FIGHTING("fight.holding(tick)");

        public final String source;

        Fact(String source) {
            this.source = source;
        }
    }

    @FunctionalInterface
    public interface Facts {
        boolean is(Fact f);
    }

    /**
     * 物品前提（作者 11-05「有鞘翅没重锤的咋办」：两列合一时按物品前提分支）。has 读快照的物品格，同技能自己查的那一处（source）；
     * 本步只声明，不进任何门
     */
    public enum Item {
        NONE("无物品前提", "—", s -> true),
        TOTEM("身上（快捷栏、副手或背包主区）有不死图腾", "TotemSwap（快捷栏的按 F 换，背包主区的取物直接进副手，hotbar_v2 §2）",
                s -> s.inv.has(ItemIds.TOTEM)),
        FOOD("身上有金苹果 / 附魔金苹果 / 食物", "Eat 的三个选择器（宿主 build 填 inv.slots / inv.packSlots；只在背包主区的由统一前奏取上来，hotbar_v2 §1）",
                s -> s.inv.has(ItemIds.HEAL)
                        || s.inv.has(ItemIds.HEAL_ENCHANTED)
                        || s.inv.has(ItemIds.FOOD)),
        SHIELD("副手或快捷栏有盾", "ShieldUse / ShieldReact（副手是盾才动）",
                s -> ItemIds.SHIELD.equals(s.inv.offhand)
                        || s.inv.slotOf(ItemIds.SHIELD) >= 0),
        SPLASH_INVISIBILITY("快捷栏或主背包有喷溅隐身药", "SplashInvisibility.tick（slotOf(#splashInvisibility) / inv.invisibilityInv）",
                s -> s.inv.slotOf(ItemIds.SPLASH_INVIS) >= 0 || s.inv.invisibilityInv >= 0),
        SPLASH_BUFF("快捷栏或主背包有五种喷溅药之一（治疗 / 抗火 / 力量 / 迅捷 / 神龟）", "BuffSplash.has",
                s -> {
                    for (int i = 0; i < Snapshot.BuffView.SELECTORS.length; i++)
                        if (s.inv.slotOf(Snapshot.BuffView.SELECTORS[i]) >= 0 || s.buff.mainSlot[i] >= 0) return true;
                    return false;
                }),
        SPLASH_HEAL("快捷栏或主背包有喷溅治疗药", "Snapshot.BuffView.hasHealing（回血做法 buffHeal 的可行性前提，M5-A 起真丢药）",
                s -> s.inv.slotOf(Snapshot.BuffView.SELECTORS[0]) >= 0 || s.buff.mainSlot[0] >= 0),
        XP_MENDING("有经验瓶，且穿着带经验修补的护甲", "MendRepair（mend.mending[] / 瓶在快捷栏或 mend.bottleInv）",
                s -> {
                    boolean mending = false;
                    for (boolean m : s.mend.mending) mending |= m;
                    return mending && (s.inv.slotOf(ItemIds.EXP_BOTTLE) >= 0 || s.mend.bottleInv >= 0);
                }),
        SHULKER_SUPPLY("背包里有装着所缺物资的潜影盒，或附近有现成的潜影盒 / 末影箱", "ShulkerRestock（restock.sources / restock.mapSite，ShulkerProbe 填）",
                s -> !s.restock.sources.isEmpty() || s.restock.mapSite != null),
        BOW_ARROWS("有弓（快捷栏或背包）且有箭", "BowShot（inv.bowSlot / bowInv / arrows）",
                s -> (s.inv.bowSlot >= 0 || s.inv.bowInv >= 0) && s.inv.arrows > 0),
        CROSSBOW("快捷栏有弩（只保持已开始的拉弩）", "CrossbowHold（activeItem = crossbow）",
                s -> s.inv.slotOf(ItemIds.CROSSBOW) >= 0),
        LIFT_GEAR("鞘翅（已穿、快捷栏，在地上时背包也算）+ 推进烟花（同），或风弹；有跨沟落点时也可用快捷栏珍珠", "FollowLift.method 与 TravelPearl.begin",
                s -> io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.method(s, s.self.pos) == io.github.noncontextual.playerecho.brain.skill.mace.FollowLift.Method.ELYTRA
                        || s.mace.wind >= 0
                        || s.lift.crossing != null && s.inv.slotOf(ItemIds.PEARL) >= 0),
        DESCEND_GEAR("珍珠 / 风弹 / 水桶 / 鞘翅 / 减伤方块之一", "Descend 做法与失足自救 rescueUsable",
                s -> s.inv.slotOf(ItemIds.PEARL) >= 0
                        || s.inv.slotOf(ItemIds.WIND) >= 0
                        || s.inv.slotOf(ItemIds.WATER_BUCKET) >= 0
                        || s.inv.slotOf(ItemIds.ELYTRA) >= 0 || s.descend.elytraSlot >= 0 || s.descend.wearingElytra
                        || s.inv.slotOf("minecraft:slime_block") >= 0 || s.inv.slotOf("minecraft:hay_block") >= 0 || s.inv.slotOf(ItemIds.COBWEB) >= 0),
        ESCAPE_GEAR("没锤：珍珠；有锤：风弹（风弹珍珠 / 风弹长矛）；直飞逃生：鞘翅", "EscapeSlot 里道具做法的手段（M5-A 起不再是挂载的可行性前提：疾跑击退不耗道具，做法各自判；珍珠 / 风弹看整个背包，hotbar_v2 §1）",
                s -> s.inv.has(ItemIds.PEARL) || s.mace.wind >= 0
                        || s.inv.has(ItemIds.WIND)
                        || s.mace.wearingElytra || s.mace.elytraHotbar >= 0 || s.mace.elytraInv >= 0),
        WEB_TOOLS("身上有剑 / 剪刀，或水桶，或珍珠，或紫颂果", "WebEscape 的候选（WebEscapeValue.score；只在背包主区的选中后由统一前奏取上来，hotbar_v2 §1）",
                s -> s.inv.has(ItemIds.SHEARS)
                        || s.inv.has(ItemIds.SWORD)
                        || s.inv.has(ItemIds.WATER_BUCKET)
                        || s.inv.has(ItemIds.PEARL)
                        || s.inv.has(ItemIds.CHORUS_FRUIT)),
        WATER("快捷栏有水桶", "Douse.wanted", s -> s.inv.slotOf(ItemIds.WATER_BUCKET) >= 0),
        MACE("背包里有锤", "MacePack.physicalCarries", s -> s.mace.carries),
        AIR_RECOVERY_GEAR("鞘翅（快捷栏或已穿、可用）或风弹——不要锤", "Recovery.begin（Recovery.java:77–79）",
                s -> (s.mace.elytraHotbar >= 0 || s.mace.wearingElytra) && s.mace.elytraUsable || s.mace.wind >= 0);

        public final String what, source;
        public final Predicate<Snapshot> has;

        Item(String what, String source, Predicate<Snapshot> has) {
            this.what = what;
            this.source = source;
            this.has = has;
        }
    }

    /** 门表达式：! && || 括号、事实名、true / false；求值按 Java 的优先级与短路 */
    public static final class Expr {
        private final String text;
        private final Node root;
        private final EnumSet<Fact> facts = EnumSet.noneOf(Fact.class);

        Expr(String text) {
            this.text = text.strip();
            this.root = new Parser(this.text, facts).parse();
        }

        public boolean eval(Facts f) {
            return root.eval(f);
        }

        public Set<Fact> facts() {
            return Collections.unmodifiableSet(facts);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    private interface Node {
        boolean eval(Facts f);
    }

    private static final class Parser {
        private final String s;
        private final EnumSet<Fact> facts;
        private int i;

        Parser(String s, EnumSet<Fact> facts) {
            this.s = s;
            this.facts = facts;
        }

        Node parse() {
            Node n = or();
            skip();
            if (i != s.length()) throw err("unexpected input");
            return n;
        }

        private Node or() {
            Node a = and();
            while (eat("||")) {
                Node l = a, r = and();
                a = f -> l.eval(f) || r.eval(f);
            }
            return a;
        }

        private Node and() {
            Node a = not();
            while (eat("&&")) {
                Node l = a, r = not();
                a = f -> l.eval(f) && r.eval(f);
            }
            return a;
        }

        private Node not() {
            if (eat("!")) {
                Node n = not();
                return f -> !n.eval(f);
            }
            if (eat("(")) {
                Node n = or();
                if (!eat(")")) throw err("missing )");
                return n;
            }
            skip();
            int start = i;
            while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) i++;
            String w = s.substring(start, i);
            if (w.isEmpty()) throw err("expected a fact");
            if (w.equals("true")) return f -> true;
            if (w.equals("false")) return f -> false;
            Fact x;
            try {
                x = Fact.valueOf(w);
            } catch (IllegalArgumentException ex) {
                throw err("unknown fact '" + w + "'");
            }
            facts.add(x);
            return f -> f.is(x);
        }

        private boolean eat(String t) {
            skip();
            if (!s.startsWith(t, i)) return false;
            i += t.length();
            return true;
        }

        private void skip() {
            while (i < s.length() && s.charAt(i) == ' ') i++;
        }

        private IllegalArgumentException err(String m) {
            return new IllegalArgumentException("skill claims: " + m + " at " + i + " in: " + s);
        }
    }

    /** 一个技能实例的占用来源：fact 为真 = 它此刻持有这些资源。skill = "host" 是宿主事实（不是技能） */
    public record Holds(String skill, Fact fact, Set<Resource> resources) {}

    /** 推进契约的信号（§4.4）：MOVE 位移、USE 读条、INV 背包 / 选格、STEP 技能自报 */
    public enum Signal { MOVE, USE, INV, STEP }

    /** 推进契约一行：skill 持有 LEGS / CARRIER 时，连续 limit tick 没有 signals 里任一个 → 判卡死 */
    public record Progress(String skill, int limit, Set<Signal> signals) {}

    /** 推进契约看的资源：持有其中之一才算「占着身体」 */
    public static final Set<Resource> BODY = Collections.unmodifiableSet(EnumSet.of(Resource.LEGS, Resource.CARRIER));

    /** 打断表里被抢方的去向（§2.3） */
    public enum Fate { SUSPEND, ABANDON, REPLACE }

    /**
     * 打断表一行（interrupts.json）：holder / preempting = 条目 id；event = 抢占方没有占用来源时表示"它在做"的事实（null = 只看占用）；
     * ignoreHolder = 抢占方开始时不看被抢方的占用（缺省 true；false = 只管被抢方在跑时抢占方开始了怎么办，开始照旧等它）
     */
    /** when：这一行只在它成立时生效（null = 总生效）；用于把按技能写的行收窄到抢占方的某个目的 */
    public record Interrupt(int index, String holder, String preempting, Fate fate, Expr event, boolean ignoreHolder, Expr when, String why) {}

    /**
     * 不算别人：技能键 skill 的条目在 when 成立时开始不看 holder（null = 任何占用）；handoff = 同一次飞行的接续 / 交接（T3），此时 holder 在做
     * 也不算对这一条的抢占（不触发打断表）；否则只是开始的例外（裁定写明的，如丢药可在后撤中开始）
     */
    public record Ignore(String skill, Fact holder, Expr when, boolean handoff) {
        public boolean appliesTo(Decl d) { return skill.equals(d.skill()) || skill.equals(d.id()); }
    }

    /**
     * 可让位的载体（fix-designs R6-2）：技能键 carrier 在跑（占用来源有一个为真）时会把载体让给条目 receiver（跟随起飞已有「yield route to confirmed mace dive」）。
     * 只进可行性的开始门反事实（{@link SkillGates#start}）：问 receiver 开不开始得了时 carrier 当作放下——它的占用来源、它的续做 cont（为真时连同同一次接续的
     * CONT_ACTIVE、TAKEOVER）都记为假。真门（挂载门、手门）照旧
     */
    public record Yield(String carrier, String receiver, Fact cont) {}

    /** S2c §2.3. A suffix after # identifies an internal gate of the same mount. */
    public record Decl(String id, String skill, Set<Resource> claims, Expr when, Expr always, Item requires, String source) {
        @Override
        public String toString() { return id; }
    }

    /*
     * holds <skill> <fact> <resources…>
     * selfblind <skills…>
     * handoff | ignore <skill> <fact|*> <condition>
     * yield <carrier> <receiver> <continuation fact>
     * <id> <skill> ; <claims|-> ; <when> ; <always> ; <item> ; <reference>
     */
    static final String TABLE = """
            # ---- 占用来源（holds）：一个事实一行；同一技能可多行 ----
            holds host BACKPACK INVENTORY
            holds buff BUFF HANDS INVENTORY LOOK
            holds sustain SUSTAIN HANDS LEGS LOOK
            holds sustain EAT_WALK HANDS
            holds retreat RETREAT LEGS LOOK
            holds restock RESTOCK HANDS INVENTORY LEGS LOOK
            holds invisibility INVIS HANDS INVENTORY LEGS LOOK
            holds mend MEND HANDS INVENTORY LEGS LOOK
            holds pickup PICKUP HANDS LEGS LOOK
            holds bow BOW HANDS LEGS LOOK
            holds lift LIFT_ACTIVE
            holds lift LIFT HANDS LEGS LOOK CARRIER
            holds descend DESCEND HANDS INVENTORY LEGS LOOK CARRIER
            holds escape ESCAPE HANDS LEGS LOOK CARRIER
            holds escape PEARL HANDS LEGS LOOK CARRIER
            holds slot SLOT HANDS LEGS LOOK CARRIER
            holds recovery RECOVERY HANDS LEGS LOOK CARRIER
            holds loadout LOADOUT HANDS INVENTORY LEGS
            holds webEscape WEB HANDS LEGS LOOK
            holds douse DOUSE HANDS LEGS LOOK
            holds follow FOLLOWING LEGS LOOK
            holds moveTo MOVING_TO LEGS LOOK
            holds regroup REGROUPING LEGS LOOK
            # 出门（S2a）只在走出门框的那一 tick 持腿：同 tick 稍后的旧近战段门关（改前出门后 act 当 tick 返回）、没在赶路的指令技能不开始；
            # 视角不持（同 tick 没有别的技能要的视角被它挡）
            holds portalExit PORTAL_EXIT LEGS
            # 打法（S2b）在接近原子的非交战阶段（走、故意站着）这一 / 上一 tick 持腿与视角；交战阶段腿归出手 / 侧移 / 卡距离零件，不持
            holds fight FIGHTING LEGS LOOK
            # ---- 自己看不见自己在跑：tick 开头先清占用（或本 tick 才置）、再问门，门每 tick 都判（同改前），不按「已在跑不过门」跳过 ----
            selfblind restock mend pickup bow portalExit fight
            # ---- 推进契约（第 4 步，§4.4）：progress <技能键> <无推进上限 tick> <信号…>。持有 LEGS / CARRIER 的技能每个都有一行（建表校验），
            # 连续上限 tick 没有任一信号 → 注册表硬结束它（forceEnd）、放下全部资源、记失败记忆、打 [stall]。信号：MOVE = 身体位移超过 0.1 格；
            # USE = 用物品读条在走（进食 / 喝药 / 拉弓 / 风弹）；INV = 背包内容或选格变了（事务一步、扔出药 / 瓶、捡起）；STEP = 技能自报的进度计数变了。
            # 原地本就要站着的（进食、丢药、补隐身、修甲、补给、捡东西、换装、拉弓、脱网）报自己的读条 / 事务，不豁免；飞行一族（起飞、下高处、逃生、
            # 空战、空中恢复，持 CARRIER）上限 60（下高处 80：它自己扔珍珠后等落地最多 60 tick），其余默认 100 ----
            progress sustain 100 MOVE USE INV
            progress retreat 100 MOVE
            progress restock 100 MOVE INV STEP
            progress invisibility 100 MOVE USE INV
            progress mend 100 MOVE INV
            progress pickup 100 MOVE INV
            progress bow 100 MOVE USE INV
            progress lift 60 MOVE USE INV
            progress descend 80 MOVE USE INV
            progress escape 60 MOVE USE INV
            progress slot 60 MOVE USE INV
            progress recovery 60 MOVE USE INV
            progress loadout 100 MOVE INV
            progress webEscape 100 MOVE USE STEP
            progress douse 100 MOVE INV
            # 命令赶路（legacy_migration S1）：寻路器故意等（桥头排队、等让路）由技能自报 STEP，登记为推进、不判卡死
            progress follow 100 MOVE STEP
            progress moveTo 100 MOVE STEP
            progress regroup 100 MOVE STEP
            # 出门每个持腿 tick 都在走向出口；走不出去（门框里卡住）100 tick 后停挂，指令技能不再被 leavingPortal 钉住
            progress portalExit 100 MOVE
            # 打法：故意站着（看不见目标时到点四处看、栖龙站位等、等高空龙看着、弩站定射击）、脱困 / 搭环格、寻路器在等或挖搭的 tick 自报 STEP
            progress fight 100 MOVE STEP
            # ---- 不算别人（<handoff|ignore> <条目技能键> <占用事实|*> <条件>）：handoff = 开始时不看、也不算抢占（不触发打断表）：同一次飞行的接续与交接（T3）、
            # 边走边吃（只占手的进食不挂起命令赶路，作者 11-06 晚）；ignore = 裁定写明的开始例外，只管开始 ----
            handoff lift LOADOUT CONT_ACTIVE && TAKEOVER
            handoff lift SLOT CONT_ACTIVE && TAKEOVER
            handoff lift ESCAPE CONT_ACTIVE && TAKEOVER
            handoff lift RECOVERY CONT_ACTIVE && TAKEOVER
            handoff lift DESCEND CONT_ACTIVE && TAKEOVER
            handoff lift SUSTAIN CONT_ACTIVE
            handoff lift EAT_WALK CONT_ACTIVE
            handoff slot LOADOUT CONT_ACTIVE && TAKEOVER
            handoff slot ESCAPE CONT_ACTIVE && TAKEOVER
            handoff slot RECOVERY CONT_ACTIVE && TAKEOVER
            handoff slot DESCEND CONT_ACTIVE && TAKEOVER
            handoff slot SUSTAIN CONT_ACTIVE
            handoff slot EAT_WALK CONT_ACTIVE
            handoff slot LIFT CONT_ACTIVE || ROUTE_FOLLOW
            handoff slot DESCEND ROUTE_DESCEND
            handoff follow EAT_WALK true
            handoff moveTo EAT_WALK true
            handoff regroup EAT_WALK true
            ignore buff RETREAT true
            # 命令赶路占腿（S1）不挡改前就与命令段并行的打法（S2b，原旧近战段：执行命令 → 打那一 tick 赶路的占用还亮着）与从它搬出的出门（S2a）、
            # 跟随起飞（起飞接手地面赶路）、背包整理（应急拿武器）
            ignore fight FOLLOWING true
            ignore fight MOVING_TO true
            ignore fight REGROUPING true
            ignore portalExit FOLLOWING true
            ignore portalExit MOVING_TO true
            ignore portalExit REGROUPING true
            ignore lift FOLLOWING true
            ignore lift MOVING_TO true
            ignore lift REGROUPING true
            ignore loadout FOLLOWING true
            ignore loadout MOVING_TO true
            ignore loadout REGROUPING true
            # 打法占腿（S2b）不挡改前就能在旧近战段跑着时开始的技能（旧近战段不持任何资源）：它们开始后打法的门（每 tick 重判）看见它们持腿就不跑，同改前
            ignore loadout FIGHTING true
            ignore buff FIGHTING true
            ignore douse FIGHTING true
            ignore douse FOLLOWING true
            ignore douse MOVING_TO true
            ignore douse REGROUPING true
            ignore sustain FIGHTING true
            ignore retreat FIGHTING true
            ignore restock FIGHTING true
            ignore invisibility FIGHTING true
            ignore escape FIGHTING true
            # S2c §3
            ignore escape#mace BOW true
            ignore engageSlotEscape BOW true
            ignore engageSlotEscape FIGHTING true
            ignore bow FIGHTING true
            ignore tntCart FIGHTING true
            ignore tntCart LOADOUT true
            ignore tridentThrow FIGHTING true
            ignore tridentThrow LOADOUT true
            ignore portalExit FIGHTING true
            ignore lift FIGHTING true
            ignore follow FIGHTING true
            ignore moveTo FIGHTING true
            ignore regroup FIGHTING true
            ignore pickup FIGHTING true
            ignore mend FIGHTING true
            # ---- 可让位的载体（yield <载体技能键> <接手条目 id> <载体的续做事实>，R6-2）：只进可行性的开始门反事实——问接手条目开不开始得了时，
            # 在跑的载体当作放下（占用与续做一并记假）；真门照旧。跟随起飞让给确认的锤砸（FollowLift.releaseDiveYield），跟随续做中看到敌人打才判得出可行 ----
            yield lift engageSlot CONT_FOLLOW
            # B3-2b（movement_fit_o11 §2.8）：追敌的赶路带着身体到攻击距离；锤战位在地上跑的宏不挡它开始（打断表 engageSlot ← lift 挂起锤战位）
            ignore lift SLOT CHASE_CARRY
            # ---- S2c §2.3 ----
            escape#mace escape ; HANDS LEGS LOOK CARRIER ; CONT_ACTIVE && CONT_DIRECT || !CONT_ACTIVE && !LEDGER ; CONT_ACTIVE && CONT_DIRECT || !CONT_ACTIVE && !LEDGER ; ESCAPE_GEAR ; S2c §2.3
            totem totem ; - ; true ; true ; TOTEM ; 无门
            maceDefence maceDefence ; - ; !SLOT || SLOT_PREPARING || MACE_WEB ; true ; NONE ; S2c §2.3 / web_play §9
            normalizer normalizer ; - ; true ; true ; NONE ; 无门
            loadout loadout ; HANDS INVENTORY LEGS ; !EAT_PENDING ; true ; NONE ; v3_contracts §9 新挂载（通用整备，没锤视图改前没有这一条）：无改前门，转写 = 推导门本身（在跑时只被下高处 / 空中恢复 / 起飞的打断行挂起）；R6-7 后续：解饿在等手时不开始
            smash smash ; - ; true ; !DESCEND_RESCUE ; MACE ; S2c §2.9：已开始的失足自救占用瞄准与用物窗口
            recovery recovery ; - ; !(SLOT || ESCAPE || PEARL) && !CONT_ACTIVE && !DESCEND && !LIFT_LAUNCHING && !AIR_ENTRY && !LIFT_CUT && !CROSSING_LANDING_SAFE ; true ; AIR_RECOVERY_GEAR ; AirRecovery 的 busy 供应器（MacePack.create；只在没在跑时判）；T5：起飞中照旧可开始——原条件写进 when；2b 起没锤也挂，没锤时另让士兵珍珠逃生；11-17 跟随飞行换甲后预测落点安全的下落不开始（LIFT_CUT）
            engageSlotEscape slot ; HANDS LEGS LOOK CARRIER ; SLOT_SIT && (CONT_ACTIVE && CONT_AIR || !CONT_ACTIVE && !LEDGER) ; SLOT_SIT && (CONT_ACTIVE && CONT_AIR || !CONT_ACTIVE && !LEDGER) ; MACE ; MacePack.engageGate(true) → FlightMountGate.engage
            buff buff ; HANDS INVENTORY LOOK ; !ESCAPE_SIT ; true ; SPLASH_BUFF ; buff 的 handsFree（H5）∧ BuffSplash.pick 原写死的「逃生情境不丢」（P2-34）；T1：丢药不 claim LEGS
            sustain sustain ; HANDS LEGS LOOK ; SUSTAIN || EAT_WALK || !HEAL_PENDING ; true ; FOOD ; S2c §2.3
            retreat retreat ; LEGS LOOK ; true ; true ; NONE ; retreatGate
            restock restock ; HANDS INVENTORY LEGS LOOK ; true ; true ; SHULKER_SUPPLY ; restock 的 handsFree（H1）
            invisibility invisibility ; HANDS INVENTORY LEGS LOOK ; true ; true ; SPLASH_INVISIBILITY ; invisibility 的 handsFree（H2）
            engageSlot slot ; HANDS LEGS LOOK CARRIER ; !SLOT_SIT && (CONT_ACTIVE && CONT_AIR || !CONT_ACTIVE && !LEDGER) ; !SLOT_SIT && (CONT_ACTIVE && CONT_AIR || !CONT_ACTIVE && !LEDGER) ; MACE ; MacePack.engageGate(false) ∧ supplyFree
            lift lift ; HANDS LEGS LOOK CARRIER ; CONT_ACTIVE && CONT_FOLLOW || !CONT_ACTIVE && !LEDGER ; CONT_ACTIVE && CONT_FOLLOW || !CONT_ACTIVE && !LEDGER ; LIFT_GEAR ; S2c §2.3
            descend descend ; - ; DESCEND || VOID_FALL || GLIDE_VOID || (LIFT_ROUTING && !LIFT_LAUNCHING || LIFT_REVOKED) && RESCUE_NEEDED || !AIR_ENTRY && !LIFT_LAUNCHING && !SLOT ; true ; DESCEND_GEAR ; S2c §2.3 / §2.9
            bowl bowl ; - ; !SLOT ; true ; NONE ; S2c §2.3
            escape escape ; - ; !SLOT && (CONT_ACTIVE && CONT_DIRECT || !CONT_ACTIVE && !LEDGER) ; CONT_ACTIVE && CONT_DIRECT || !CONT_ACTIVE && !LEDGER ; ESCAPE_GEAR ; S2c §2.3：锤宏持载体时由它自己的逃生做法应答，普通逃生不可报开始可行；体内手门见子声明
            escape#flight escape ; HANDS LEGS LOOK CARRIER ; !ELYTRA_NET ; true ; ESCAPE_GEAR ; EscapeSlot 直飞候选的 flight 门（MacePack.attach，两视图都有：第 2 步漏转写）
            bow bow ; HANDS LEGS LOOK ; true ; true ; BOW_ARROWS ; bowGate
            portalExit portalExit ; LEGS LOOK CARRIER ; !(SLOT && HAS_TARGET && !SLOT_APPROACH) ; true ; NONE ; S2c §2.3
            postureKeep postureKeep ; HANDS ; true ; true ; NONE ; S2a 姿态车道：体内手门（HANDS 空闲）；原近战段体内头三行
            tntCart tntCart ; HANDS LEGS LOOK ; true ; true ; NONE ; pvp_riptide_mace_cart
            tridentThrow tridentThrow ; HANDS LEGS LOOK ; true ; true ; NONE ; pvp_riptide_mace_cart
            fight fight ; LEGS LOOK ; true ; true ; NONE ; S2b 打法挂载（弩 / 等龙 / 游击 / 击退流 / 暴击流），取代旧近战段（原 melee 行的没锤视图：LEGS / LOOK / CARRIER 空闲，CARRIER 的持有者都持腿）；资源门只管开始（gateOnlyStarts）
            endRing endRing ; - ; true ; true ; NONE ; legacy_migration S1 指令技能：搭环格不在资源层排队（同改前命令段里的那一支）
            portalFollow portalFollow ; - ; true ; true ; NONE ; legacy_migration S1 指令技能：进门不在资源层排队（同改前）
            follow follow ; LEGS LOOK ; true ; true ; NONE ; legacy_migration S1：跟随是腿的正式持有者；腿 / 视角被别的技能占着（在吃、在补给、在飞）时不开始，打断表挂起
            moveTo moveTo ; LEGS LOOK ; true ; true ; NONE ; legacy_migration S1：命令走路是腿的正式持有者（同 follow）
            regroup regroup ; LEGS LOOK ; true ; true ; NONE ; legacy_migration S1：归队走路是腿的正式持有者（同 follow）
            stand stand ; - ; true ; true ; NONE ; legacy_migration S1 闲置候选：只写停顿，不占资源
            wander wander ; - ; true ; true ; NONE ; legacy_migration S1 闲置候选：只写停顿，走动归 Idle
            idle idle ; - ; true ; true ; NONE ; S2c §2.3
            jumpReset jumpReset ; - ; !SLOT || SLOT_GROUND ; true ; NONE ; S2c §2.3
            shieldReact shieldReact ; - ; !SLOT || SLOT_GROUND ; true ; SHIELD ; S2c §2.3
            comboBreak comboBreak ; - ; (!SLOT || SLOT_GROUND) && !ESCAPE_WIND_LAUNCH ; true ; NONE ; S2c §2.3：逃生已经时序化扔风弹与起跳，反射跳让出该段
            engage engage ; - ; !SLOT || SLOT_GROUND ; true ; NONE ; S2c §2.3
            sprintTail sprintTail ; - ; !SLOT || SLOT_GROUND ; true ; NONE ; S2c §2.3
            keepRange keepRange ; - ; !SLOT || SLOT_GROUND ; true ; NONE ; S2c §2.3
            crowd crowd ; - ; true ; true ; NONE ; 改前挂载无门；体内读打法阶段 s.fight 与 s.crowd（R6-3 补挂）
            strafe strafe ; - ; !SLOT || SLOT_GROUND ; true ; NONE ; S2c §2.3
            shieldUse shieldUse ; - ; !SLOT || SLOT_GROUND ; true ; SHIELD ; S2c §2.3
            crossbow crossbow ; - ; true ; true ; CROSSBOW ; 无门
            aimTrack aimTrack ; - ; !SLOT || SLOT_GROUND ; true ; NONE ; S2c §2.3
            compose compose ; - ; true ; true ; NONE ; 无门；体内读 host.marching（R5）
            pickup pickup ; HANDS INVENTORY LEGS LOOK ; !RESTOCK_WORKING ; true ; NONE ; pickup 的 handsFree（H3）
            webEscape webEscape ; - ; true ; true ; WEB_TOOLS ; 无门；体内：目标在触及内不开始
            douse douse ; HANDS LEGS LOOK ; !ESCAPE_SIT ; true ; WATER ; 着火倒水（SITUATIONS S20）：避险时不开始
            mend mend ; HANDS INVENTORY LEGS LOOK ; !RESTOCK_WORKING ; true ; XP_MENDING ; mend 的 handsFree（H6）
            buffHeal buffHeal ; - ; true ; true ; SPLASH_HEAL ; 无门（M5-A：回血做法「喷治疗」，被选中才丢；手由 BuffSplash.peer 与姿态那一份互让，占用并进 BUFF 事实）
            ceremony ceremony ; - ; true ; true ; NONE ; 仪态车道（stance_v3 §4、§5）：无门；体内读 s.ceremony，设了一直生效
            blastDefence blastDefence ; - ; true ; true ; NONE ; 防爆（design/blast_defence.md §6）：反射，无门；体内读 s.blast（看见的爆炸物、本军轰炸区）
            webPlay webPlay ; - ; true ; true ; NONE ; 交战里的放网（design/web_play.md §5 W-A）：反射，无门；体内看需要（交战）、网、放置权限、自己的那一刀
            """;

    public static final String HOST = "host";
    static final List<Holds> HOLDS = new ArrayList<>();
    private static final List<Decl> DECLS = new ArrayList<>();
    private static final Set<String> SELF_BLIND = new LinkedHashSet<>();
    private static final List<Ignore> IGNORES = new ArrayList<>();
    private static final List<Yield> YIELDS = new ArrayList<>();
    private static final Map<String, Progress> PROGRESS = new LinkedHashMap<>();
    private static final List<Interrupt> INTERRUPTS = new ArrayList<>();
    /** 优先级层（interrupts.json layers，作者 11-08）：条目 id → 1..6，数小优先 */
    private static final Map<String, Integer> LAYERS = new LinkedHashMap<>();
    /** 索引（建表后不变）：id → 声明；声明 → 预编译门表 / 它抢占的技能键 */
    private static final Map<String, Decl> BY_ID = new LinkedHashMap<>();
    private static final Map<Decl, Set<String>> PREEMPTS = new java.util.IdentityHashMap<>();
    private static final Map<Decl, Plan> PLANS = new java.util.IdentityHashMap<>();
    /** 打断表的资源路径 */
    public static final String INTERRUPTS_RESOURCE = "/fakesoldiers/interrupts.json";

    static {
        for (String raw : TABLE.split("\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("holds ")) {
                String[] w = line.split(" +");
                EnumSet<Resource> rs = EnumSet.noneOf(Resource.class);
                for (int k = 3; k < w.length; k++) rs.add(Resource.valueOf(w[k]));
                HOLDS.add(new Holds(w[1], Fact.valueOf(w[2]), Collections.unmodifiableSet(rs)));
                continue;
            }
            if (line.startsWith("selfblind ")) {
                Collections.addAll(SELF_BLIND, line.substring("selfblind ".length()).strip().split(" +"));
                continue;
            }
            if (line.startsWith("progress ")) {
                String[] w = line.split(" +");
                EnumSet<Signal> sig = EnumSet.noneOf(Signal.class);
                for (int k = 3; k < w.length; k++) sig.add(Signal.valueOf(w[k]));
                if (sig.isEmpty()) throw new IllegalStateException("skill claims: progress without signals: " + line);
                if (PROGRESS.put(w[1], new Progress(w[1], Integer.parseInt(w[2]), Collections.unmodifiableSet(sig))) != null)
                    throw new IllegalStateException("skill claims: progress declared twice for '" + w[1] + "'");
                continue;
            }
            if (line.startsWith("yield ")) {
                String[] w = line.split(" +");
                if (w.length != 4) throw new IllegalStateException("skill claims: expected 'yield <carrier> <receiver> <fact>': " + line);
                YIELDS.add(new Yield(w[1], w[2], Fact.valueOf(w[3])));
                continue;
            }
            if (line.startsWith("ignore ") || line.startsWith("handoff ")) {
                String[] w = line.split(" +", 4);
                IGNORES.add(new Ignore(w[1], w[2].equals("*") ? null : Fact.valueOf(w[2]), new Expr(w[3]), w[0].equals("handoff")));
                continue;
            }
            String[] f = line.split(";", -1);
            if (f.length != 6) throw new IllegalStateException("skill claims: expected 6 fields: " + line);
            String[] head = f[0].strip().split(" +");
            Expr when = new Expr(f[2]), always = new Expr(f[3]);
            Item item = Item.valueOf(f[4].strip());
            if (head.length != 2) throw new IllegalStateException("skill claims: expected id and skill: " + line);
            EnumSet<Resource> claims = EnumSet.noneOf(Resource.class);
            if (!f[1].strip().equals("-"))
                for (String resource : f[1].strip().split(" +")) claims.add(Resource.valueOf(resource));
            Decl d = new Decl(head[0], head[1], Collections.unmodifiableSet(claims), when, always, item, f[5].strip());
            if (BY_ID.putIfAbsent(d.id(), d) != null) throw new IllegalStateException("skill claims: " + d.id() + " declared twice");
            DECLS.add(d);
        }
        for (Holds h : HOLDS)
            if (!h.skill().equals(HOST) && !known(h.skill())) throw new IllegalStateException("skill claims: holds for unknown skill '" + h.skill() + "'");
        for (String s : SELF_BLIND) if (!known(s)) throw new IllegalStateException("skill claims: selfblind for unknown skill '" + s + "'");
        for (Ignore i : IGNORES) if (!known(i.skill()) && of(i.skill()) == null) throw new IllegalStateException("skill claims: ignore for unknown skill '" + i.skill() + "'");
        for (Yield y : YIELDS) {
            if (!known(y.carrier()) || HOLDS.stream().noneMatch(h -> h.skill().equals(y.carrier())))
                throw new IllegalStateException("skill claims: yield from '" + y.carrier() + "' that holds nothing");
            if (DECLS.stream().noneMatch(d -> d.id().equals(y.receiver()))) throw new IllegalStateException("skill claims: yield to unknown entry '" + y.receiver() + "'");
            if (y.cont() != Fact.CONT_AIR && y.cont() != Fact.CONT_FOLLOW && y.cont() != Fact.CONT_DIRECT)
                throw new IllegalStateException("skill claims: yield continuation must be a CONT_ source fact: " + y);
        }
        for (String k : PROGRESS.keySet()) if (!known(k)) throw new IllegalStateException("skill claims: progress for unknown skill '" + k + "'");
        // 推进契约（§4.4）：持有 LEGS / CARRIER 的技能都要声明自己的推进；没有豁免名单
        for (Holds h : HOLDS)
            if (!h.skill().equals(HOST) && !Collections.disjoint(h.resources(), BODY) && !PROGRESS.containsKey(h.skill()))
                throw new IllegalStateException("skill claims: '" + h.skill() + "' holds " + h.resources() + " but declares no progress line");
        loadInterrupts();
        for (Decl x : DECLS) {
            List<Interrupt> held = new ArrayList<>();
            Set<String> skills = new LinkedHashSet<>();
            for (Interrupt r : INTERRUPTS) {
                if (r.holder().equals(entry(x.id())) && of(r.preempting()) != null) held.add(r);
                Decl hd = of(r.holder());
                if (r.preempting().equals(entry(x.id())) && hd != null && r.ignoreHolder()) skills.add(hd.skill());
            }
            PREEMPTS.put(x, Collections.unmodifiableSet(skills));
            PLANS.put(x, new Plan(x, List.copyOf(held)));
        }
    }

    private static boolean known(String skill) {
        return DECLS.stream().anyMatch(d -> d.skill().equals(skill));
    }

    /** interrupts.json（§2.3 打断表 = 数据）：每行 holder / preempting / fate，可选 event、why */
    private static void loadInterrupts() {
        try (java.io.InputStream in = SkillClaims.class.getResourceAsStream(INTERRUPTS_RESOURCE)) {
            if (in == null) throw new IllegalStateException("skill claims: " + INTERRUPTS_RESOURCE + " missing");
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseReader(
                    new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("layers")) throw new IllegalStateException("skill claims: " + INTERRUPTS_RESOURCE + " has no priority layers");
            for (var e : root.getAsJsonObject("layers").entrySet()) {
                if (!e.getKey().matches("[1-6]")) continue;
                for (com.google.gson.JsonElement id : e.getValue().getAsJsonArray())
                    if (LAYERS.put(id.getAsString(), Integer.parseInt(e.getKey())) != null)
                        throw new IllegalStateException("skill claims: entry '" + id.getAsString() + "' has two priority layers");
            }
            for (Decl d : DECLS)
                if (!LAYERS.containsKey(d.id())) throw new IllegalStateException("skill claims: entry '" + d.id() + "' has no priority layer in " + INTERRUPTS_RESOURCE);
            for (String id : LAYERS.keySet())
                if (DECLS.stream().noneMatch(d -> d.id().equals(id))) throw new IllegalStateException("skill claims: priority layer names an unknown entry '" + id + "'");
            for (com.google.gson.JsonElement e : root.getAsJsonArray("rows")) {
                com.google.gson.JsonObject o = e.getAsJsonObject();
                String holder = o.get("holder").getAsString(), pre = o.get("preempting").getAsString();
                if (DECLS.stream().noneMatch(d -> d.id().equals(holder)) || DECLS.stream().noneMatch(d -> d.id().equals(pre)))
                    throw new IllegalStateException("skill claims: interrupt row names an unknown entry: " + o);
                Fate fate = Fate.valueOf(o.get("fate").getAsString().toUpperCase(java.util.Locale.ROOT));
                Expr event = o.has("event") ? new Expr(o.get("event").getAsString()) : null;
                boolean ignore = !o.has("ignoreHolder") || o.get("ignoreHolder").getAsBoolean();
                Expr when = o.has("when") ? new Expr(o.get("when").getAsString()) : null;
                INTERRUPTS.add(new Interrupt(INTERRUPTS.size(), holder, pre, fate, event, ignore, when, o.has("why") ? o.get("why").getAsString() : ""));
            }
        } catch (java.io.IOException ex) {
            throw new IllegalStateException("skill claims: cannot read " + INTERRUPTS_RESOURCE, ex);
        }
    }

    public static List<Decl> decls() {
        return Collections.unmodifiableList(DECLS);
    }

    public static List<Holds> holds() {
        return Collections.unmodifiableList(HOLDS);
    }

    /** 条目 id 的优先级层（1 最高 … 6 最低，interrupts.json layers；作者 11-08 优先级不变量） */
    public static int layer(String entryId) {
        Integer l = LAYERS.get(entryId);
        if (l == null) throw new IllegalArgumentException("skill claims: no priority layer for '" + entryId + "'");
        return l;
    }

    public static List<Interrupt> interrupts() {
        return Collections.unmodifiableList(INTERRUPTS);
    }

    public static List<Ignore> ignores() {
        return Collections.unmodifiableList(IGNORES);
    }

    public static List<Yield> yields() {
        return Collections.unmodifiableList(YIELDS);
    }

    /**
     * 开始门反事实里让给条目 x 的载体放下时记为假的事实（R6-2）：在跑的载体的占用来源，与它的续做事实（为真时连同同一次接续的 CONT_ACTIVE、TAKEOVER）。
     * x 没有 yield 行、或载体没在跑为空集（可改）
     */
    public static EnumSet<Fact> yielded(Decl x, Facts f) {
        EnumSet<Fact> off = EnumSet.noneOf(Fact.class);
        for (Yield y : YIELDS) {
            if (!y.receiver().equals(x.id())) continue;
            boolean on = false;
            for (Holds h : HOLDS) if (h.skill().equals(y.carrier()) && f.is(h.fact())) on = true;
            if (!on) continue;
            for (Holds h : HOLDS) if (h.skill().equals(y.carrier())) off.add(h.fact());
            if (f.is(y.cont())) Collections.addAll(off, y.cont(), Fact.CONT_ACTIVE, Fact.TAKEOVER);
        }
        return off;
    }

    public static Set<String> selfBlind() {
        return Collections.unmodifiableSet(SELF_BLIND);
    }

    /** 推进契约（技能键 → 一行），表里的顺序 */
    public static Map<String, Progress> progress() {
        return Collections.unmodifiableMap(PROGRESS);
    }

    /** 没登记为 null */
    public static Decl of(String id) {
        return BY_ID.get(id);
    }

    /** 条目 id（去掉 #面） */
    public static String entry(String id) {
        int i = id.indexOf('#');
        return i < 0 ? id : id.substring(0, i);
    }

    /** x 在打断表里抢占 skill 这个技能的条目（开始时不看它的占用） */
    static boolean preempts(Decl x, String skill) {
        return PREEMPTS.getOrDefault(x, Set.of()).contains(skill);
    }

    /** 持有 r 的技能键（含宿主事实 HOST；按 holds 表顺序取第一个），没人持有为 null（M0 探针 HolderProbe） */
    public static String holder(Resource r, Facts f) {
        for (Holds h : HOLDS) if (h.resources().contains(r) && f.is(h.fact())) return h.skill();
        return null;
    }

    /** ，除 except 这些技能键外有没有谁持有 r（含宿主事实） */
    public static boolean anyHolds(Resource r, Facts f, Set<String> except) {
        for (Holds h : HOLDS)
            if (h.resources().contains(r) && !except.contains(h.skill()) && f.is(h.fact())) return true;
        return false;
    }

    /**
     * 一条声明的门表（建表后不变，表本身都是 static 初始化里建好的不可变数据，没有原地会变的输入）。求值顺序、短路与读事实的序列同改前逐行求值
     * （单测按读事实序列逐次对照）：free 保留被 x 抢占的行、只记一位——改前先读占用事实再判抢占，这里照读，事实读法即使有副作用也不变
     */
    public static final class Plan {
        final Decl decl;
        final boolean selfBlind;
        /** running：x 自己技能键的占用事实（holds 表顺序） */
        final Fact[] own;
        /** free：、别的技能（含宿主事实）、资源与 claims 有交集的占用行；行 i 被 x 抢占；行 i 的 ignore 条件（IGNORES 顺序） */
        final Fact[] free;
        final boolean[] preempted;
        final Expr[][] ignore;
        /** 打断表里 x 作被抢方的行与每行的触发表 */
        final List<Interrupt> rows;
        final Fact[][] trigger;
        final Expr[][][] handoff;

        private Plan(Decl x, List<Interrupt> rows) {
            decl = x;
            this.rows = rows;
            selfBlind = SELF_BLIND.contains(x.skill());
            List<Fact> own = new ArrayList<>(), free = new ArrayList<>();
            List<Boolean> pre = new ArrayList<>();
            List<Expr[]> ign = new ArrayList<>();
            for (Holds h : HOLDS) {
                if (h.skill().equals(x.skill())) own.add(h.fact());
                if (h.skill().equals(x.skill()) || Collections.disjoint(h.resources(), x.claims())) continue;
                free.add(h.fact());
                pre.add(preempts(x, h.skill()));
                ign.add(whens(x, h, false));
            }
            this.own = own.toArray(new Fact[0]);
            this.free = free.toArray(new Fact[0]);
            preempted = new boolean[pre.size()];
            for (int i = 0; i < preempted.length; i++) preempted[i] = pre.get(i);
            ignore = ign.toArray(new Expr[0][]);
            trigger = new Fact[rows.size()][];
            handoff = new Expr[rows.size()][][];
            for (int i = 0; i < rows.size(); i++) {
                Decl p = of(rows.get(i).preempting());
                List<Fact> fs = new ArrayList<>();
                List<Expr[]> hs = new ArrayList<>();
                if (p != null)
                    for (Holds h : HOLDS)
                        if (h.skill().equals(p.skill())) {
                            fs.add(h.fact());
                            hs.add(whens(x, h, true));
                        }
                trigger[i] = p == null ? null : fs.toArray(new Fact[0]);
                handoff[i] = hs.toArray(new Expr[0][]);
            }
        }

        /** 对 (x, h) 成立的 ignore / handoff 行的条件，按 IGNORES 顺序 */
        private static Expr[] whens(Decl x, Holds h, boolean handoffOnly) {
            List<Expr> out = new ArrayList<>();
            for (Ignore i : IGNORES)
                if ((i.handoff() || !handoffOnly) && i.appliesTo(x) && (i.holder() == null || i.holder() == h.fact())) out.add(i.when());
            return out.toArray(new Expr[0]);
        }

        private static boolean any(Expr[] es, Facts f) {
            for (Expr e : es) if (e.eval(f)) return true;
            return false;
        }

        public Decl decl() {
            return decl;
        }

        /** 自己的占用来源有一个为真，selfblind 的技能恒假 */
        public boolean running(Facts f) {
            if (selfBlind) return false;
            for (Fact h : own) if (f.is(h)) return true;
            return false;
        }

        /** 资源空闲，忽略可被抢占及命中 ignore 的占用 */
        public boolean free(Facts f) {
            for (int i = 0; i < free.length; i++) if (f.is(free[i]) && !(preempted[i] || any(ignore[i], f))) return false;
            return true;
        }

        /** 开始门 = 资源空闲 ∧ when */
        public boolean derived(Facts f) {
            return free(f) && decl.when().eval(f);
        }

        /** 未挂起 ∧ always ∧（已在跑 ∨ 开始门） */
        public boolean gate(Facts f, boolean suspended) {
            return !suspended && decl.always().eval(f) && (running(f) || derived(f));
        }

        /** 打断表里 x 作被抢方的行 */
        public List<Interrupt> rows() {
            return rows;
        }

        /** 抢占方持有且 handoff 不成立，或 event 成立 */
        public boolean triggered(int i, Facts f) {
            Fact[] fs = trigger[i];
            if (fs == null) return false;
            Expr when = rows.get(i).when();
            if (when != null && !when.eval(f)) return false;
            Expr[][] hs = handoff[i];
            for (int j = 0; j < fs.length; j++) if (f.is(fs[j]) && !any(hs[j], f)) return true;
            Expr ev = rows.get(i).event();
            return ev != null && ev.eval(f);
        }
    }

    /** heldBody 的表：技能键 → 它的占用行（holds 表顺序）与各行是否含身体资源 */
    private static final Map<String, Holds[]> OWN_HOLDS = new java.util.HashMap<>();
    private static final Map<String, boolean[]> OWN_BODY = new java.util.HashMap<>();
    /** 技能键 → 它的占用行（不可变） */
    private static final Map<String, List<Holds>> HOLDS_OF = new java.util.HashMap<>();
    /** 视图 → 技能键 → 这个技能键的声明（DECLS 顺序） */
    private static final Map<String, List<Decl>> DECLS_OF = new LinkedHashMap<>();

    static {
        for (Holds h : HOLDS) HOLDS_OF.computeIfAbsent(h.skill(), k -> new ArrayList<>()).add(h);
        HOLDS_OF.replaceAll((k, v) -> Collections.unmodifiableList(v));
        HOLDS_OF.forEach((k, v) -> {
            OWN_HOLDS.put(k, v.toArray(new Holds[0]));
            boolean[] body = new boolean[v.size()];
            for (int i = 0; i < body.length; i++) body[i] = !Collections.disjoint(v.get(i).resources(), BODY);
            OWN_BODY.put(k, body);
        });
        for (Decl d : DECLS) DECLS_OF.computeIfAbsent(d.skill(), k -> new ArrayList<>()).add(d);
        DECLS_OF.replaceAll((k, v) -> List.copyOf(v));
    }

    /** 这条声明的门表 */
    public static Plan plan(Decl x) {
        return PLANS.get(x);
    }

    /** 这一条的门表；没登记为 null */
    public static Plan plan(String id) {
        Decl d = of(id);
        return d == null ? null : PLANS.get(d);
    }

    /** 某技能实例的占用来源 */
    public static List<Holds> holdsOf(String skill) {
        return HOLDS_OF.getOrDefault(skill, List.of());
    }

    public static List<Decl> declsOf(String skill) {
        return DECLS_OF.getOrDefault(skill, List.of());
    }

    /** 这个技能此刻持有的身体资源（LEGS / CARRIER）连同同一行的其余资源；不持有为空集 */
    public static Set<Resource> heldBody(String skill, Facts f) {
        EnumSet<Resource> out = EnumSet.noneOf(Resource.class);
        Holds[] rows = OWN_HOLDS.get(skill);
        if (rows == null) return out;
        boolean[] bodyRow = OWN_BODY.get(skill);
        boolean body = false;
        for (int i = 0; i < rows.length; i++)
            if (f.is(rows[i].fact())) {
                out.addAll(rows[i].resources());
                body |= bodyRow[i];
            }
        return body ? out : EnumSet.noneOf(Resource.class);
    }
}
