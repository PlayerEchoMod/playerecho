package io.github.noncontextual.playerecho.brain.skill.melee;

import io.github.noncontextual.playerecho.brain.control.route.Primitives;
import io.github.noncontextual.playerecho.brain.core.HotbarSlot;
import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Mechanics;
import io.github.noncontextual.playerecho.brain.core.MeleeArm;
import io.github.noncontextual.playerecho.brain.core.NeedLayer;
import io.github.noncontextual.playerecho.brain.core.Range;
import io.github.noncontextual.playerecho.brain.core.ShieldFront;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.MaceKit;

/**
 * 左键用哪件、破盾用哪件（docs/design/item_categories.md §11）：按每格的原版属性对眼前这个目标估血，不看物品名。
 * 近战各招、空闲切回、出生手持都问这里；宿主建的快照一份只算一次
 */
public final class Arms {
    private Arms() {}

    /** 往后看多少 tick */
    static final double WINDOW = 40;
    /** 举着盾的对手有多少时间挡得住；看见它一直举着就往 1 靠，先验的分量是一个 WINDOW */
    private static final double COVER = ShieldFront.COVER;
    /** 换格占一 tick，蓄力从头来 */
    static final int SWAP = 1;

    public static MeleeArm main(Snapshot s, HabitView h) {
        return choice(s, h).main();
    }

    public static MeleeArm best(Snapshot s, HabitView h) {
        return choice(s, h).best();
    }

    public static MeleeArm breaker(Snapshot s, HabitView h) {
        return choice(s, h).breaker();
    }

    static MeleeArm.Choice choice(Snapshot s, HabitView h) {
        if (s.inv.arms == null) return choose(s, named(s), h);
        if (s.inv.choice == null) s.inv.choice = choose(s, s.inv.arms, h);
        return s.inv.choice;
    }

    /** 没有快照（出生发装备）：对没穿甲的人每 tick 打得最疼的那格，没有为 −1 */
    public static int slot(MeleeArm[] hotbar, HabitView h) {
        var best = choose(new Snapshot(), hotbar, h).main();
        return best == null ? -1 : best.slot();
    }

    /** 能破盾的那件，盾冷却最久的优先，快捷栏里有就不看背包；划不划算由调用方算。没有为 null */
    public static MeleeArm opener(Snapshot s) {
        MeleeArm out = null;
        for (var a : arms(s)) {
            if (a == null || a.disable() <= 0) continue;
            if (out != null && a.slot() > 8 && out.slot() < 9) break;
            if (out == null || a.disable() > out.disable()) out = a;
        }
        return out;
    }

    /** 快捷栏里能破盾的那格，没有为 −1 */
    public static int openerSlot(Snapshot s) {
        var a = opener(s);
        return a == null || a.slot() > 8 ? -1 : a.slot();
    }

    /** 手上那件；不是左键武器为 null */
    public static MeleeArm held(Snapshot s) {
        int at = heldSlot(s);
        return at < 0 ? null : arms(s)[at];
    }

    public static boolean weapon(Snapshot s, int slot) {
        return slot >= 0 && arms(s)[slot] != null;
    }

    /** HOTBAR 通道的取值：类别选择器指的就是它时写类别，否则写格号 */
    public static Object key(Snapshot s, MeleeArm a) {
        if (a == null) return null;
        String cls = "#" + a.cls();
        return s.inv.slotOf(cls) == a.slot() ? cls : new HotbarSlot(a.slot());
    }

    /** 从背包取它用的选择器；类别和物品 id 指的都是另一件时为 null */
    public static String fetch(Snapshot s, MeleeArm a) {
        if (a == null || a.slot() < 9) return null;
        String cls = "#" + a.cls();
        return s.inv.where(cls).slot() == a.slot() ? cls : s.inv.where(a.id()).slot() == a.slot() ? a.id() : null;
    }

    private static MeleeArm[] arms(Snapshot s) {
        return s.inv.arms == null ? named(s) : s.inv.arms;
    }

    /** 只写了类别、没有宿主读数的快照（合成夹具）：按类别的原版基础值补 */
    private static MeleeArm[] named(Snapshot s) {
        var out = new MeleeArm[36];
        name(s, out, ItemIds.SWORD, s.mace.sword);
        name(s, out, ItemIds.AXE, s.mace.axe);
        name(s, out, ItemIds.MACE, s.mace.mace);
        return out;
    }

    private static void name(Snapshot s, MeleeArm[] out, String selector, int hint) {
        int at = s.inv.where(selector).slot();
        if (at < 0) at = hint;
        if (at < 0 || at >= out.length) return;
        String cls = selector.substring(1);
        out[at] = new MeleeArm(at, cls, selector, Mechanics.baseDamage(cls), Mechanics.attackCooldownTicks(cls), 0,
                ItemIds.AXE.equals(selector) ? 100 : 0);
    }

    private static int heldSlot(Snapshot s) {
        int named = s.inv.arms == null ? s.inv.slotOf("#" + s.self.mainHandClass) : -1;
        return named >= 0 ? named : s.inv.selected;
    }

    /** 离蓄满的一下还有几 tick */
    private static double ready(Snapshot s, MeleeArm a, int held) {
        return a.slot() == held ? Math.max(0, 1 - s.self.attackProgress) * s.self.attackPerTick
                : SWAP + (a.slot() > 8 ? s.inv.fetchTicks : 0) + a.cooldown();
    }

    static double cover(Snapshot s) {
        var t = s.target();
        if (t == null || !t.visible || !t.raising && !t.blocking || !ShieldFront.inFront(t, s.self.pos)) return 0;
        return t.shieldHolds() * (COVER * WINDOW + t.raiseTicks) / (WINDOW + t.raiseTicks);
    }

    /** 走到它跟前起 WINDOW tick 里打掉多少血 */
    private static double worth(Snapshot s, MeleeArm a, int held, double walk, double cover) {
        double rate = a.rate(s.target());
        if (cover > 0 && a.slot() == held && a.disable() > 0) {
            // 手上这件就能破盾：先挨挡一下，盾冷却里全额，之后盾又回来
            double down = Math.min(a.disable(), WINDOW);
            return rate * (Math.max(0, down - a.cooldown()) + (WINDOW - down) * (1 - cover));
        }
        return rate * Math.max(0, WINDOW - Math.max(0, ready(s, a, held) - walk)) * (1 - cover);
    }

    private static MeleeArm.Choice choose(Snapshot s, MeleeArm[] arms, HabitView h) {
        var t = s.target();
        int held = heldSlot(s);
        double cover = cover(s), walk = t == null ? WINDOW : t.inReach ? 0 : Math.max(0, t.dist - Range.MELEE_REACH) / Primitives.RUN;
        String like = like(arms, h);
        MeleeArm main = null, quick = null, best = null;
        double mainTop = -1, quickTop = 0, bestTop = 0, band = NeedLayer.Table.get().tieBand();
        for (var a : arms) {
            // 打得还没拳头疼的不算武器
            if (a == null || a.damage() <= 1) continue;
            double taste = like != null && like.equals(a.cls()) ? band : 0, rate = a.rate(t) * WINDOW + taste;
            if (rate > bestTop) {
                bestTop = rate;
                best = a;
            }
            if (a.slot() > 8) continue;
            if (rate > quickTop) {
                quickTop = rate;
                quick = a;
            }
            double v = worth(s, a, held, walk, cover) + taste;
            if (v > mainTop) {
                mainTop = v;
                main = a;
            }
        }
        return breaker(s, arms, held, cover, quick, main, best);
    }

    /** 本兵的偏好（习惯 mace.groundWeapon）里快捷栏有的那一类；没有这条习惯为 null */
    private static String like(MeleeArm[] arms, HabitView h) {
        if (h == null || h.str("mace.groundWeapon", null) == null || io.github.noncontextual.playerecho.brain.data.Perfect.on(h)) return null;
        boolean axe = false, mace = false, sword = false;
        for (int i = 0; i < 9; i++) {
            String cls = arms[i] == null ? null : arms[i].cls();
            axe |= "axe".equals(cls);
            mace |= "mace".equals(cls);
            sword |= "sword".equals(cls);
        }
        return MaceKit.groundWeapon(h, axe, mace, sword);
    }

    /**
     * 专门换过去破盾：盾没了的那段时间里 quick 多打出的血，减去换过去、换回来、重新蓄力少打的。
     * 盾没了的时间不超过打空它要的时间，所以差一下就死的不去破，除非它一直举着不放
     */
    private static MeleeArm.Choice breaker(Snapshot s, MeleeArm[] arms, int held, double cover, MeleeArm quick, MeleeArm main, MeleeArm best) {
        if (quick == null) return new MeleeArm.Choice(main, best, null, 0);
        double rate = quick.rate(s.target()), ready = ready(s, quick, held), fight = s.foeEhp / rate, top = 0;
        double up = Math.max(COVER * (s.target() == null ? 1 : s.target().shieldHolds()), cover);
        MeleeArm out = null;
        for (var a : arms) {
            if (a == null || a.disable() <= 0) continue;
            // 破盾不看蓄力，换上就能砍
            double at = a.slot() == held ? 0 : SWAP + (a.slot() > 8 ? s.inv.fetchTicks : 0);
            double back = a == quick ? a.cooldown() : SWAP + quick.cooldown();
            double open = Math.min(fight, Math.max(0, a.disable() - back)), lost = Math.max(0, at + back - ready);
            double v = rate * (up * open - (1 - up) * lost);
            if (v > top) {
                top = v;
                out = a;
            }
        }
        return new MeleeArm.Choice(main, best, out, top);
    }
}
