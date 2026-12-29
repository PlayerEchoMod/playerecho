package io.github.noncontextual.playerecho.brain.skill.reflex;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import io.github.noncontextual.playerecho.brain.skill.Status;
import io.github.noncontextual.playerecho.brain.skill.melee.Arms;

/**
 * 装备不变量（docs/SKILLS.md §5.6）。副手：副手不是 OffhandHome 就换上（快捷栏的按 F，只在背包主区的取物直接进副手，hotbar_v2 §1/§2、R6-6），
 * 图腾占手时让路；副手为空时以 REFLEX 申请，宿主要副手空出弹药（Hands.clearOffhand）时按它的档，否则 BASELINE（开背包换物，R1126 H1）。
 * 主武器一条见 restoreWeapon（R1126 H2）。胸甲随 P2b 加入。
 */
public final class EquipmentNormalizer extends Reflex {
    private final OffhandSwap swap;
    private final EquipAttempt chest = new EquipAttempt();
    private final GroundElytraPreference groundElytra = new GroundElytraPreference();
    /**
     * 选格或用方块搭路后空闲多久才切回武器（AC-HOTBAR-1，design/hotbar_flicker.md §3.3）：别的技能刚换到吃的 / 盾 / 图腾（空闲滚快捷栏经过、被打断的滚轮）时
     * 立刻切回就是 A → B → A 频闪（ac_bridge_4 实测 idle ↔ 本技能 18 次）；要比频闪窗口（4 tick）长
     */
    static final int SETTLE = 5;
    /** 多少 tick 内够得着人算锤快落下；够得着 = 眼睛到碰撞箱（格） */
    private static final int STRIKE_LEAD = 3;
    private static final double STRIKE_REACH = 2.9;
    private int lastSelected = -1;
    private long lastBusyAt;
    private int groundEquipSlot = -1;

    public EquipmentNormalizer(OffhandSwap swap) {
        this.swap = swap;
    }

    @Override
    public String id() {
        return "equipmentNormalizer";
    }

    @Override
    public Status tick(SkillRun r, SkillContext c, IntentSink out) {
        groundElytra.update(c.snap, c.habit);
        if (!c.snap.mace.wearingElytra) chest.reset();
        if (!groundElytra.keep()) groundEquipSlot = -1;
        Snapshot.InventoryView inv = c.snap.inv;
        if (inv.selected != lastSelected) {
            lastBusyAt = lastSelected < 0 ? Long.MIN_VALUE / 2 : c.snap.tick;
            lastSelected = inv.selected;
        }
        // 连续搭路/补平台会反复使用同一格方块，选格没变也不算空闲（AC-HOTBAR-1）。
        if (c.snap.nav.handBusy && inv.selected >= 0
                && (inv.selected == inv.slotOf(ItemIds.BLOCK) || ItemIds.BLOCK.equals("#" + c.self().mainHandClass))) lastBusyAt = c.snap.tick;
        // 仪态管着副手（stance_v3 §4，打起来也照设定）：副手 / 图腾这一条让路；主手也管着时主武器这一条也让路
        if (c.snap.offHeld()) {
            swap.reset();
            if (!c.snap.mainHeld()) restoreWeapon(r, c, out);
            return Status.RUNNING;
        }
        if (swap.claimed) {
            // 图腾占手：换副手归 TotemSwap；图腾已在副手（TotemSwap 不再按键）时主武器这一条照做
            if (ItemIds.TOTEM.equals(inv.offhand)) restoreWeapon(r, c, out);
            return Status.RUNNING;
        }
        OffhandHome.Pick pick = OffhandHome.of(c.snap, c.habit);
        String home = pick.item();
        Snapshot.Where at = OffhandHome.inPlace(inv, home) ? Snapshot.Where.NONE : inv.where(home);
        // 快捷栏格号；只在背包主区 = −1，由 OffhandSwap 取物进副手
        int slot = at.loc() == Snapshot.Where.Loc.HOTBAR ? at.slot() : -1;
        boolean move = slot >= 0 || at.pack() && !(ItemIds.TOTEM.equals(home) && swap.refilling(c.snap.tick));
        // 正在吃东西时不为常态副手或兜底盾换手（选格会打断进食）；只有空副手补图腾（REFLEX）照换（BEHIND1214 #4）
        boolean totemRefill = inv.offhand == null && ItemIds.TOTEM.equals(home);
        if (move && !totemRefill && (c.self().activeConsumable || c.self().usingItem)) {
            swap.reset();
            return Status.RUNNING;
        }
        if (move) {
            // 副手空着补上为 REFLEX（垫盾除外），宿主要副手空出弹药时按申请方的档，其余 BASELINE
            Band band = inv.offhand == null && !(pick.fallback() && ItemIds.SHIELD.equals(home)) ? Band.REFLEX
                    : c.snap.host.offhandClear != null ? c.snap.host.offhandClear : Band.BASELINE;
            // 锤快落到人身上的这几 tick 手归出锤，空副手落地再补
            if (band == Band.REFLEX && !c.self().onGround && inv.selected >= 0 && inv.selected == c.snap.mace.mace
                    && io.github.noncontextual.playerecho.brain.skill.MaceKit.contact(c.snap, 1, STRIKE_LEAD, STRIKE_REACH) != null) return Status.RUNNING;
            boolean[] sent = {false};
            swap.step(c, home, slot, r, band, false, i -> {
                sent[0] = true;
                out.submit(i);
            });
            // R1126 H2：常态副手换物不动选格，等它的这几 tick 主武器这一条照做
            if (!sent[0] && OffhandSwap.routine(band)) restoreWeapon(r, c, out);
            return Status.RUNNING;
        }
        swap.reset();
        restoreWeapon(r, c, out);
        return Status.RUNNING;
    }

    /**
     * 主武器不变量（R1126 H2）：选中格不是本兵按当前打法的主武器（StyleWeapon），没在用物品、手没被别的事占着、选格已静置 SETTLE，就切回主武器。
     * 别的技能要换格时按仲裁压过这里的 BASELINE（2026-10-26：replay 里吃完牛排中位拿着 202 tick）
     */
    private void restoreWeapon(SkillRun r, SkillContext c, IntentSink out) {
        if (c.snap.descend.screenOpen || !c.snap.inv.cursorEmpty) return;
        var m = c.snap.mace;
        if (m.column && m.wearingElytra && !m.airSkillActive && !c.self().usingItem
                && (c.self().onGround || (c.self().inWater && !c.self().gliding)) && m.chestHotbar >= 0 && !groundElytra.keep()) {
            // 地面或水里接战中穿着鞘翅极其脆弱，若只用 BASELINE 会被近战技能的 HOTBAR 压住导致一直不穿胸甲；
            // 未在用物品且处于战斗或有目标时提升为 REFLEX 立刻穿回胸甲
            if (chest.cooling(c.snap.tick)) return;
            chest.start(c.snap.tick, false);
            boolean combatSwap = c.snap.need == io.github.noncontextual.playerecho.brain.core.Need.FIGHT || c.snap.target() != null;
            out.submit(Intent.of(r).band(combatSwap ? Band.REFLEX : Band.BASELINE)
                    .put(Channel.HOTBAR, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(m.chestHotbar))
                    .put(Channel.MOUSE_R, io.github.noncontextual.playerecho.brain.core.Button.CLICK));
            return;
        }
        if (!m.wearingElytra && m.elytraHotbar >= 0 && groundElytra.canStart(c.snap)) {
            if (c.snap.tick % 3 == 0) {
                groundEquipSlot = m.elytraHotbar;
                out.submit(Intent.of(r).band(Band.BASELINE)
                        .put(Channel.HOTBAR, new io.github.noncontextual.playerecho.brain.core.HotbarSlot(m.elytraHotbar))
                        .put(Channel.MOUSE_R, io.github.noncontextual.playerecho.brain.core.Button.CLICK));
            }
            return;
        }
        Snapshot.InventoryView inv = c.snap.inv;
        // Only our own ground swap leaves armor in the selected wing slot; never take another skill's selection.
        if (groundEquipSlot >= 0 && m.wearingElytra) {
            if (!groundElytra.keep() || inv.selected != groundEquipSlot || m.chestHotbar != groundEquipSlot) groundEquipSlot = -1;
            else {
                if (!c.self().usingItem && inv.slotLock == 0 && !m.inventoryBusy && c.snap.tick - lastBusyAt >= SETTLE) {
                    Object weapon = io.github.noncontextual.playerecho.brain.skill.style.StyleWeapon.of(c);
                    if (weapon != null) out.submit(Intent.of(r).band(Band.BASELINE).put(Channel.HOTBAR, weapon));
                    groundEquipSlot = -1;
                }
                return;
            }
        }
        if (c.snap.mainHeld() || c.self().usingItem || inv.slotLock != 0 || c.snap.tick - lastBusyAt < SETTLE) return;
        // 手被空战 / 下降 / 拉升 / 逃生、滑翔或寻路放块 / 挖掘占着（R1126 I1）
        if (m.airSkillActive || c.self().gliding || c.snap.nav.handBusy) return;
        Object weapon = io.github.noncontextual.playerecho.brain.skill.style.StyleWeapon.of(c);
        if (weapon == null || inv.selected == (weapon instanceof io.github.noncontextual.playerecho.brain.core.HotbarSlot h ? h.slot() : inv.slotOf((String) weapon)) || io.github.noncontextual.playerecho.brain.skill.style.StyleWeapon.held(c)) return;
        out.submit(Intent.of(r).band(Band.BASELINE).put(Channel.HOTBAR, weapon));
    }

    /**
     * 最疼的那件只在背包主区（design/threat_1201.md §8：隐身入场穿完装备时手上那件放进背包）：由统一前奏取回快捷栏。仪态管着主手时不取；
     * 快捷栏已有同一种类的、类别表里没有的也不取：它们在快捷栏记 0 分（LoadoutPlan），取上来又会被换下去
     */
    @Override
    public String moveItem(SkillContext c) {
        if (c.snap.mainHeld()) return null;
        var best = Arms.best(c.snap, c.habit);
        String[] kinds = c.snap.inv.mainKinds;
        if (best == null || best.slot() < 9 || !io.github.noncontextual.playerecho.brain.core.ItemCategories.get().weapon(kinds[best.slot()])) return null;
        for (int i = 0; i < 9; i++) if (kinds[i] != null && kinds[i].equals(kinds[best.slot()])) return null;
        return Arms.fetch(c.snap, best);
    }

    @Override
    void onDenied(Intent i) {
        swap.denied(i);
    }
}
