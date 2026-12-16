package io.github.noncontextual.playerecho.brain.skill.escape;

import io.github.noncontextual.playerecho.brain.core.ItemIds;
import io.github.noncontextual.playerecho.brain.core.Aim;
import io.github.noncontextual.playerecho.brain.core.AtomFailMemory;
import io.github.noncontextual.playerecho.brain.core.Ballistics;
import io.github.noncontextual.playerecho.brain.core.Band;
import io.github.noncontextual.playerecho.brain.core.Button;
import io.github.noncontextual.playerecho.brain.core.Channel;
import io.github.noncontextual.playerecho.brain.core.Intent;
import io.github.noncontextual.playerecho.brain.core.IntentSink;
import io.github.noncontextual.playerecho.brain.core.Rng;
import io.github.noncontextual.playerecho.brain.core.Situation;
import io.github.noncontextual.playerecho.brain.core.Snapshot;
import io.github.noncontextual.playerecho.brain.core.Vec3;
import io.github.noncontextual.playerecho.brain.data.ContentRegistry;
import io.github.noncontextual.playerecho.brain.data.HabitView;
import io.github.noncontextual.playerecho.brain.skill.SkillContext;
import io.github.noncontextual.playerecho.brain.skill.SkillRun;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * WebEscape（vexbot_reference §2.4，0.8.6 第 6 项）：三选一的前提（剪刀一律砍、下界不倒水、珍珠冷却落到别的做法、空集不动）、权重与情境乘子、
 * 倒水 / 收水 / 珍珠的逐 tick 时序、效果确认与失败记忆（PLACE 倒水格 / USE 珍珠 / DIG 网格）。旧代码（只有 WebCut）上这些都不存在
 */
class WebEscapeTest {
    static final WebEscape.Params P = WebEscape.Params.of(ContentRegistry.get().skill("webEscape").json);
    static final String SWORD_ID = "minecraft:diamond_sword";

    final Snapshot s = new Snapshot();
    final Map<String, Double> habits = new HashMap<>();
    final HabitView h = new HabitView() {
        public double num(String path, double fallback) {
            return habits.getOrDefault(path, fallback);
        }

        public String str(String path, String fallback) {
            return fallback;
        }
    };
    final AtomFailMemory fails = new AtomFailMemory();
    final List<Intent> out = new ArrayList<>();
    final IntentSink sink = out::add;
    final PearlLandingTerrainTest.Voxels terrain = PearlLandingTerrainTest.floor();
    boolean cutting = true, fight;
    int cuts;
    Rng rng = Rng.seeded(11);
    WebEscape skill = new WebEscape(o -> {
        cuts++;
        return cutting;
    }, () -> fight, terrain, P, null);
    final SkillRun run = new SkillRun(skill, null, Band.ESCAPE, 0, 0, Situation.IDLE);

    WebEscapeTest() {
        habits.put("tier.reaction", 3.0);
        habits.put("tier.place", 3.0);
        habits.put("tier.pearlThrow", 3.0);
        s.tick = 1000;
        s.self.pos = new Vec3(0.5, 0, 0.5);
        s.self.eye = new Vec3(0.5, 1.62, 0.5);
        s.self.hp = s.self.maxHp = 20;
        s.self.onGround = true;
        s.inv.selected = 0;
        trapped(true);
        sword(0);
    }

    void trapped(boolean on) {
        s.web.trapped = on;
        s.web.cutCell = on ? new Vec3(0, 1, 0) : null;
        s.web.waterCell = on ? new Vec3(0, 2, 0) : null;
        s.web.waterAim = on ? new Vec3(0.5, 0, 0.5) : null;
    }

    void item(int slot, String id, int count) {
        s.inv.hotbarItems[slot] = id;
        if (id == null) return;
        s.inv.slots.putIfAbsent(id, slot);
        s.inv.counts.merge(id, count, Integer::sum);
    }

    void clearSlot(int slot) {
        String id = s.inv.hotbarItems[slot];
        s.inv.hotbarItems[slot] = null;
        if (id == null) return;
        s.inv.slots.remove(id);
        s.inv.counts.remove(id);
    }

    void sword(int slot) {
        item(slot, SWORD_ID, 1);
        s.inv.slots.put("#sword", slot);
    }

    List<Intent> tick() {
        out.clear();
        skill.tick(run, new SkillContext(s, null, null, h, null, rng, 0, fails), sink);
        s.tick++;
        return List.copyOf(out);
    }

    static Object get(List<Intent> intents, Channel c) {
        for (Intent i : intents) if (i.has(c)) return i.get(c);
        return null;
    }

    /** 一次被困：被困一 tick（选做法），然后网没了一 tick（这次结束） */
    WebEscape.Branch episode() {
        trapped(true);
        tick();
        WebEscape.Branch b = skill.branch();
        trapped(false);
        tick();
        return b;
    }

    @Test
    void slowCutPrefersUsableWaterButKeepsTheOnlyEscape() {
        s.web.slowCut = true;
        s.web.waterAllowed = true;
        habits.put("webEscape.cut", 100.0);
        item(2, ItemIds.WATER_BUCKET, 1);
        assertEquals(WebEscape.Branch.WATER, episode());
        s.web.waterAllowed = false;
        assertEquals(WebEscape.Branch.CUT, episode());
        s.web.waterAllowed = true;
        habits.put("webEscape.water", 0.0);
        assertEquals(WebEscape.Branch.CUT, episode());
    }

    @Test
    void shearsAlwaysCutEvenWhenOtherHabitsDominate() {
        item(1, ItemIds.SHEARS, 1);
        item(2, ItemIds.WATER_BUCKET, 1);
        item(3, ItemIds.PEARL, 16);
        habits.put("webEscape.cut", 0.01);
        habits.put("webEscape.water", 5.0);
        habits.put("webEscape.pearl", 5.0);
        for (int i = 0; i < 50; i++) assertEquals(WebEscape.Branch.CUT, episode(), "episode " + i);
        assertEquals(50, skill.chosen[0]);
    }

    @Test
    void netherNeverPoursWater() {
        item(1, ItemIds.WATER_BUCKET, 1);
        habits.put("webEscape.water", 100.0);
        for (int i = 0; i < 200; i++) {
            trapped(true);
            s.web.waterAllowed = false;
            tick();
            assertEquals(WebEscape.Branch.CUT, skill.branch(), "episode " + i);
            trapped(false);
            tick();
        }
        assertEquals(0, skill.chosen[1], "下界 WATER 选中次数 = 0");
    }

    @Test
    void pearlOnCooldownFallsThroughWithoutIdling() {
        item(1, ItemIds.PEARL, 16);
        habits.put("webEscape.pearl", 100.0);
        s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        for (int i = 0; i < 30; i++) {
            trapped(true);
            int before = cuts;
            tick();
            assertEquals(WebEscape.Branch.CUT, skill.branch());
            assertEquals(before + 1, cuts, "冷却中的珍珠不让这一 tick 空转：同一 tick 就去砍");
            trapped(false);
            tick();
        }
        assertEquals(0, skill.chosen[2]);
    }

    @Test
    void emptySetSubmitsNothing() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
        for (int i = 0; i < 20; i++) assertTrue(tick().isEmpty());
        assertEquals(0, cuts);
        assertNull(skill.branch());
    }

    @Test
    void targetInReachKeepsFighting() {
        fight = true;
        item(1, ItemIds.WATER_BUCKET, 1);
        for (int i = 0; i < 20; i++) assertTrue(tick().isEmpty());
        assertEquals(0, cuts);
        assertEquals(0, skill.chosen[0] + skill.chosen[1] + skill.chosen[2]);
    }

    /** 三种都可用、无情境时实际分布 = 习惯权重归一（0.6 / 0.25 / 0.15，±0.03） */
    @Test
    void distributionFollowsHabitWeights() {
        item(1, ItemIds.WATER_BUCKET, 1);
        item(2, ItemIds.PEARL, 16);
        int n = 3000;
        int[] k = new int[3];
        for (int i = 0; i < n; i++) k[episode().ordinal()]++;
        assertEquals(0.6, k[0] / (double) n, 0.03, "CUT");
        assertEquals(0.25, k[1] / (double) n, 0.03, "WATER");
        assertEquals(0.15, k[2] / (double) n, 0.03, "PEARL");
    }

    @Test
    void situationMultipliers() {
        SkillContext c = new SkillContext(s, null, null, h, null, rng, 0, fails);
        double[] base = skill.weights(c);
        assertArrayEquals(new double[]{0.6, 0.25, 0.15}, base, 1e-9);
        // 追击中：目标在远离
        Snapshot.EnemyView t = new Snapshot.EnemyView();
        t.pos = new Vec3(8.5, 0, 0.5);
        t.estVel = new Vec3(0.2, 0, 0);
        t.dist = 8;
        s.targets.add(t);
        double[] chase = skill.weights(c);
        assertEquals(base[2] * P.chasePearl(), chase[2], 1e-9);
        assertEquals(base[0], chase[0], 1e-9);
        // 看得见的敌人贴近：CUT、WATER 降，PEARL 升
        s.targets.clear();
        t.estVel = Vec3.ZERO;
        t.pos = new Vec3(2.5, 0, 0.5);
        t.visible = true;
        s.targets.add(t);
        double[] near = skill.weights(c);
        assertEquals(base[0] * P.hitCut(), near[0], 1e-9);
        assertEquals(base[1] * P.hitWater(), near[1], 1e-9);
        assertEquals(base[2] * P.hitPearl(), near[2], 1e-9);
    }

    /** 选水桶转头 → 准星对上倒水格才右键（隔 clickGap 才会再点）→ 水下去后等网消失 → 换空桶对准水源收水 → 水桶数恢复 */
    @Test
    void waterSequenceWithEffectConfirmationAndPickup() {
        item(1, ItemIds.WATER_BUCKET, 1);
        habits.put("webEscape.cut", 0.0);
        habits.put("webEscape.pearl", 0.0);
        List<Intent> t1 = tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch());
        assertEquals(ItemIds.WATER_BUCKET, get(t1, Channel.HOTBAR));
        assertEquals(Aim.steady(s.web.waterAim), get(t1, Channel.LOOK));
        assertEquals(Button.RELEASE, get(t1, Channel.MOUSE_R), "准星还没对上倒水格：不按");
        assertEquals(io.github.noncontextual.playerecho.brain.core.Move.NONE, get(t1, Channel.MOVE_PLANAR), "倒水时不走");
        s.inv.selected = 1;
        s.web.waterAimed = true;
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        for (int i = 1; i < P.clickGap(); i++) assertEquals(Button.RELEASE, get(tick(), Channel.MOUSE_R), "一桶水不连点两下");
        // 水放进倒水格，手里变空桶
        clearSlot(1);
        item(1, ItemIds.BUCKET, 1);
        s.web.waterPlaced = true;
        tick();
        assertEquals(1, skill.poured);
        assertNotEquals(Button.CLICK, get(tick(), Channel.MOUSE_R), "等网冲掉时不按右键");
        // 网冲掉了：收水
        trapped(false);
        s.web.source = new Vec3(0, 2, 0);
        List<Intent> p1 = tick();
        assertEquals(1, skill.done[1], "网没了 = WATER 见效");
        assertEquals(ItemIds.BUCKET, get(p1, Channel.HOTBAR));
        assertEquals(Aim.steady(new Vec3(0.5, 2.5, 0.5)), get(p1, Channel.LOOK));
        s.web.drainAimed = true;
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        clearSlot(1);
        item(1, ItemIds.WATER_BUCKET, 1);
        tick();
        assertEquals(1, skill.collected);
        assertFalse(skill.busy());
    }

    /** 倒了水网没冲掉：耐心到期写 (PLACE, 倒水格)，收回水，换别的做法 */
    @Test
    void waterThatDoesNotClearTheWebIsRememberedAndAnotherWayIsChosen() {
        item(1, ItemIds.WATER_BUCKET, 1);
        habits.put("webEscape.cut", 1e-9);
        habits.put("webEscape.pearl", 0.0);
        habits.put("webEscape.patience", 20.0);
        tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch());
        s.inv.selected = 1;
        s.web.waterAimed = true;
        tick();
        clearSlot(1);
        item(1, ItemIds.BUCKET, 1);
        s.web.waterPlaced = true;
        tick();
        for (int i = 0; i < 21; i++) tick();
        assertEquals(1, skill.failed[1]);
        assertTrue(fails.failed(AtomFailMemory.Kind.PLACE, WebEscape.key(new Vec3(0, 2, 0)), (int) s.tick), "倒水格进失败记忆");
        // 收水
        s.web.source = new Vec3(0, 2, 0);
        s.web.drainAimed = true;
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        clearSlot(1);
        item(1, ItemIds.WATER_BUCKET, 1);
        tick();
        assertEquals(1, skill.collected);
        int before = cuts;
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch(), "这次被困里 WATER 不再选");
        assertEquals(before + 1, cuts);
    }

    @Test
    void waterNeverAimedFailsAndIsRemembered() {
        item(1, ItemIds.WATER_BUCKET, 1);
        habits.put("webEscape.cut", 0.0);
        habits.put("webEscape.pearl", 0.0);
        for (int i = 0; i <= P.waterAimPatience() + 2; i++) tick();
        assertEquals(1, skill.failed[1]);
        assertTrue(fails.failed(AtomFailMemory.Kind.PLACE, WebEscape.key(new Vec3(0, 2, 0)), (int) s.tick));
        assertEquals(0, skill.poured);
    }

    /** 砍不动（宿主的 cutWeb 不砍了而人还在网里）：写 (DIG, 网格)，同一 tick 起换别的做法 */
    @Test
    void cutStoppingFallsBackAndRemembersTheCell() {
        item(1, ItemIds.WATER_BUCKET, 1);
        habits.put("webEscape.water", 1e-9);
        habits.put("webEscape.pearl", 0.0);
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
        cutting = false;
        tick();
        assertEquals(1, skill.failed[0]);
        assertTrue(fails.failed(AtomFailMemory.Kind.DIG, WebEscape.key(new Vec3(0, 1, 0)), (int) s.tick));
        tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch());
    }

    private void aimPearl() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
        item(2, ItemIds.PEARL, 16);
        List<Intent> t1 = tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
        assertEquals(ItemIds.PEARL, get(t1, Channel.HOTBAR));
        assertEquals(Button.RELEASE, get(t1, Channel.MOUSE_R));
        Aim look = (Aim) get(t1, Channel.LOOK);
        Vec3 d = look.at().sub(s.self.eye);
        s.self.yaw = (float) Ballistics.yawTo(d.x(), d.z());
        s.self.pitch = (float) Ballistics.pitchTo(d.x(), d.y(), d.z());
        s.inv.selected = 2;
    }

    @Test
    void pearlThrowsWhenAimedAndConfirmsByLanding() {
        aimPearl();
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        s.inv.counts.put(ItemIds.PEARL, 15);
        assertTrue(tick().isEmpty());
        assertTrue(tick().isEmpty());
        assertEquals(0, skill.done[2]);
        s.self.pos = new Vec3(4.5, 0, 0.5);
        trapped(false);
        tick();
        assertEquals(1, skill.done[2]);
        assertFalse(skill.busy());
        assertEquals(0, fails.strikes(AtomFailMemory.Kind.USE, WebEscape.PEARL_KEY));
    }

    @Test
    void pearlThatNeverArrivesIsRemembered() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
        item(2, ItemIds.PEARL, 16);
        Aim look = (Aim) get(tick(), Channel.LOOK);
        Vec3 d = look.at().sub(s.self.eye);
        s.self.yaw = (float) Ballistics.yawTo(d.x(), d.z());
        s.self.pitch = (float) Ballistics.pitchTo(d.x(), d.y(), d.z());
        s.inv.selected = 2;
        tick();
        s.inv.counts.put(ItemIds.PEARL, 15);
        for (int i = 0; i <= P.flight() + 1; i++) tick();
        assertEquals(1, skill.failed[2]);
        assertEquals(1, fails.strikes(AtomFailMemory.Kind.USE, WebEscape.PEARL_KEY), "珍珠进失败记忆，不原样连扔");
        tick();
        assertNull(skill.branch(), "唯一的做法失败过：这次被困不再选");
        // backoff_audit_1207 §6.3 H5：前提（背包、脚格、岩浆）不变时不立刻重扔；背包变了立刻可扔
        int now = (int) s.tick;
        s.self.hp = 20;
        assertFalse(fails.worth(AtomFailMemory.Kind.USE, WebEscape.PEARL_KEY, WebEscape.pearlPremise(s), now,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PEARL, WebEscape.pearlCost(s)), "same premise: not again at once");
        // SUITE1207 回归修复 B1：自己的背包变动（砍网磨剑、补珍珠）不算前提变化，挪了格才算
        s.inv.version++;
        s.inv.counts.put(ItemIds.PEARL, 16);
        assertFalse(fails.worth(AtomFailMemory.Kind.USE, WebEscape.PEARL_KEY, WebEscape.pearlPremise(s), now,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PEARL, WebEscape.pearlCost(s)), "own inventory churn: still not again at once");
        s.self.pos = s.self.pos.add(new io.github.noncontextual.playerecho.brain.core.Vec3(2, 0, 0));
        assertTrue(fails.worth(AtomFailMemory.Kind.USE, WebEscape.PEARL_KEY, WebEscape.pearlPremise(s), now,
                io.github.noncontextual.playerecho.brain.control.route.Primitives.RETRY_HALF_PEARL, WebEscape.pearlCost(s)), "moved to another cell: retry now");
    }

    @Test
    void lowTierReactsLaterTopTierImmediately() {
        assertEquals(0, P.react()[3], "档 3 不额外等");
        habits.put("tier.reaction", 0.0);
        for (int i = 0; i < P.react()[0]; i++) {
            tick();
            assertNull(skill.branch(), "反应延迟内不动 " + i);
        }
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
    }

    // ---- hotbar_v2 §1 §2：工具只在背包主区也能选；选中后报招式物品，这一 tick 不动手，等统一前奏取上来 ----

    @Test
    void shearsOnlyInThePackAreChosenAndFetchedBeforeCutting() {
        s.inv.packSlots.put(ItemIds.SHEARS, 19);
        habits.put("webEscape.cut", 0.01);
        habits.put("webEscape.water", 5.0);
        cuts = 0;
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch(), "shears anywhere still always cut");
        assertEquals(0, cuts, "no cutting on the tick the shears are still in the pack");
        assertEquals(ItemIds.SHEARS, skill.moveItem(new SkillContext(s, null, null, h, null, rng, 0, fails)), "fetch the shears first");
        s.inv.packSlots.remove(ItemIds.SHEARS);
        item(4, ItemIds.SHEARS, 1);
        assertNull(skill.moveItem(new SkillContext(s, null, null, h, null, rng, 0, fails)), "on the hotbar: nothing to fetch");
    }

    @Test
    void aWaterBucketOnlyInThePackMakesWaterPossible() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
        s.web.waterAllowed = true;
        s.inv.packSlots.put(ItemIds.WATER_BUCKET, 27);
        tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch(), "the only tool is the pack bucket");
        assertEquals(ItemIds.WATER_BUCKET, skill.moveItem(new SkillContext(s, null, null, h, null, rng, 0, fails)));
    }

    /** 共享效用因子：高爆发（俯冲重锤）与多敌围攻压低慢速砍网、抬高倒水与珍珠；平静时剩 1 颗珍珠温和抑制珍珠权重 */
    @Test
    void sharedUtilityFactorsModulateBranchWeights() {
        s.self.hp = 20;
        SkillContext c = new SkillContext(s, null, null, h, null, rng, 0, fails);
        double[] base = skill.weights(c);

        // 1) 平静局面仅剩 1 颗珍珠 → 温和抑制珍珠，保留给保命
        item(2, ItemIds.PEARL, 1);
        double[] scarce = skill.weights(c);
        assertTrue(scarce[2] < base[2], "剩 1 颗珍珠时平静脱网应抑制珍珠权重");
        assertEquals(base[0], scarce[0], 1e-9);

        // 2) 高爆发（头顶俯冲重锤）→ 慢速砍网大降、倒水与珍珠大升
        Snapshot.ThreatView dive = new Snapshot.ThreatView();
        dive.id = 7;
        dive.pos = new Vec3(2.5, 10, 0.5);
        dive.vel = new Vec3(0, -0.8, 0);
        dive.visible = true;
        s.threats.add(dive);
        double[] burst = skill.weights(c);
        assertTrue(burst[0] < base[0] * 0.6, "高爆发下慢速砍网应大幅降低: " + burst[0] + " vs " + base[0]);
        assertTrue(burst[1] > base[1] * 1.2, "高爆发下快速倒水应抬升");
        assertTrue(burst[2] > base[2] * 1.8, "高爆发下珍珠脱网应大幅抬升: " + burst[2] + " vs " + base[2]);
    }

    @Test
    void lethalPearlIsExcludedAndRecheckedAtClick() {
        s.self.hp = 5;
        item(2, ItemIds.PEARL, 16);
        habits.put("webEscape.pearl", 100.0);
        assertEquals(WebEscape.Branch.CUT, episode());
        trapped(true);
        clearSlot(2);
        s.self.absorption = 1;
        aimPearl();
        s.self.absorption = 0;
        assertTrue(tick().isEmpty());
        assertNull(skill.branch());
    }

    @Test
    void deniedClickCannotTurnUnrelatedMovementIntoSuccess() {
        aimPearl();
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        s.self.pos = new Vec3(5, 0, 0);
        trapped(false);
        for (int i = 0; i < P.clickGap(); i++) assertTrue(tick().isEmpty());
        assertEquals(0, skill.done[2]);
        assertEquals(1, skill.failed[2]);
        assertFalse(skill.busy());
    }

    @Test
    void flightObservesDisappearanceEvenWhenFighting() {
        aimPearl();
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        fight = true;
        s.self.ownPearls++;
        for (int i = 0; i < P.clickGap() + 1; i++) assertTrue(tick().isEmpty());
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
        var c = new SkillContext(s, null, null, h, null, rng, 0, fails);
        assertTrue(skill.maintains(c));
        assertFalse(skill.feasible(c));
        assertFalse(skill.busy(), "WEB must not reserve HANDS, LEGS or LOOK");
        s.self.ownPearls--;
        for (int i = 0; i <= WebEscape.GONE_GRACE; i++) assertTrue(tick().isEmpty());
        assertEquals(1, skill.failed[2]);
        assertFalse(skill.busy());
    }

    @Test
    void immediateArrivalCanConfirmFromCooldownBeforeInventoryUpdate() {
        aimPearl();
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        s.self.pos = new Vec3(4.5, 0, 0.5);
        trapped(false);
        assertTrue(tick().isEmpty());
        assertEquals(1, skill.done[2]);
    }
}
