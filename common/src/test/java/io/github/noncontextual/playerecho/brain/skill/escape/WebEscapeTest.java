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
 * WebEscape（vexbot_reference §2.4，design/web_play.md §1.7）：效用选法的行为结论（日常按习惯砍 / 倒水、爆发赶在砍完之前扔珍珠、回到同一片网不连扔、
 * 最后一颗不为没危险的网花掉、下界不倒水、做的过程中危险到了改扔珍珠），倒水 / 收水 / 珍珠的逐 tick 时序、效果确认与失败记忆（PLACE 倒水格 / USE 珍珠 / DIG 网格）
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
    int cuts, cutTicks = 9;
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
        s.web.cutTicks = on ? cutTicks : 0;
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

    /** 悬空慢拆、没有危险：砍和倒水按习惯都会出现，珍珠不扔 */
    @Test
    void slowCutWithoutDangerIsAHabitCallAndNeverAPearl() {
        cutTicks = 41;
        item(1, ItemIds.WATER_BUCKET, 1);
        item(2, ItemIds.PEARL, 16);
        for (int i = 0; i < 300; i++) episode();
        assertTrue(skill.chosen[0] > 30 && skill.chosen[1] > 30, "both cut and water: " + skill.chosen[0] + " / " + skill.chosen[1]);
        assertEquals(0, skill.chosen[2]);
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

    /** 日常有剑有水有珍珠、没有危险：砍和倒水差不多，份额 = 习惯归一（±0.05）；明显差的珍珠不扔 */
    @Test
    void distributionFollowsHabitWeights() {
        item(1, ItemIds.WATER_BUCKET, 1);
        item(2, ItemIds.PEARL, 16);
        var context = new SkillContext(s, null, null, h, null, rng, 0, fails);
        double[] u = skill.score(context, false).u();
        Vec3 above = s.web.waterCell;
        s.web.waterCell = new Vec3(1, 1, 0);
        s.web.falls = true;
        assertTrue(skill.score(context, false).u()[1] < u[1]);
        s.web.falls = false;
        assertEquals(u[1], skill.score(context, false).u()[1]);
        s.web.waterCell = above;
        s.web.feed(above, s.tick);
        assertTrue(skill.score(context, false).alternative() > u[1]);
        s.web.feed(above, s.tick + 5);
        assertEquals(0, s.web.incoming(s.tick + 5, 5));
        s.web.feed(null, s.tick);
        assertEquals(P.walkOut(), skill.score(context, false).alternative());
        assertTrue(u[1] - u[2] > 1);
        double wc = 0.6, ww = 0.25;
        int n = 3000;
        int[] k = new int[4];
        for (int i = 0; i < n; i++) k[episode().ordinal()]++;
        assertEquals(wc / (wc + ww), k[0] / (double) n, 0.05, "CUT");
        assertEquals(ww / (wc + ww), k[1] / (double) n, 0.05, "WATER");
        assertEquals(0, k[2], "PEARL");
    }

    /** 贴身挨打、看得见拿锤的人（高爆发因子拉满），但没有推演出会砸到自己的俯冲 */
    void meleeNextToMaceWielder() {
        Snapshot.EnemyView near = new Snapshot.EnemyView();
        near.id = 3;
        near.pos = new Vec3(2.5, 0, 0.5);
        near.dist = 2;
        near.visible = true;
        near.mainHandClass = "mace";
        s.targets.add(near);
    }

    void diveFrom(double height) {
        Snapshot.ThreatView dive = new Snapshot.ThreatView();
        dive.id = 7;
        dive.pos = new Vec3(0.5, height, 0.5);
        dive.vel = new Vec3(0, -1.5, 0);
        dive.visible = true;
        dive.mainHandClass = "mace";
        dive.frame = s.tick;
        s.threats.add(dive);
    }

    void tntIn(int ticks) {
        Snapshot.BlastView.Explosive tnt = new Snapshot.BlastView.Explosive();
        tnt.kind = io.github.noncontextual.playerecho.brain.core.Blast.Kind.TNT;
        tnt.pos = tnt.centre = new Vec3(3.5, 0, 0.5);
        tnt.ticks = ticks;
        tnt.power = 4;
        tnt.frame = s.tick;
        s.blast.list.add(tnt);
    }

    /** 挨打、看得见锤手、脚不着地慢拆：有水桶就倒水，珍珠权重再高也不扔 */
    @Test
    void usableBucketBeatsPearlUnderPressure() {
        meleeNextToMaceWielder();
        cutTicks = 41;
        item(1, ItemIds.WATER_BUCKET, 1);
        item(2, ItemIds.PEARL, 16);
        habits.put("webEscape.pearl", 5.0);
        for (int i = 0; i < 200; i++) assertEquals(WebEscape.Branch.WATER, episode(), "episode " + i);
        assertEquals(0, skill.chosen[2]);
    }

    /** 没水桶、有剑、挨打但没有赶在前面的爆发：砍网；拿掉剑后珍珠照样选得出（证明珍珠本身可用） */
    @Test
    void noBucketCutsInsteadOfPearling() {
        meleeNextToMaceWielder();
        item(2, ItemIds.PEARL, 16);
        habits.put("webEscape.pearl", 5.0);
        for (int i = 0; i < 200; i++) assertEquals(WebEscape.Branch.CUT, episode(), "episode " + i);
        assertEquals(0, skill.chosen[2]);
        clearSlot(0);
        s.inv.slots.remove("#sword");
        assertEquals(WebEscape.Branch.PEARL, episode());
    }

    /** 3 格外的 TNT 赶在悬空砍完之前炸（站着挨会死）：扔珍珠；引信还远（horizon 外）：先砍 */
    @Test
    void blastBeforeTheCutFinishesPearlsOtherwiseCuts() {
        item(2, ItemIds.PEARL, 16);
        cutTicks = 41;
        tntIn(20);
        assertEquals(WebEscape.Branch.PEARL, episode());
        s.blast.list.clear();
        tntIn(P.horizon() + 30);
        assertEquals(WebEscape.Branch.CUT, episode());
    }

    /** 悬空砍到一半，身边落下一颗 20 tick 后炸的 TNT：做的过程中重算，改扔珍珠，赶在爆炸之前出手 */
    @Test
    void aBlastThatComesCloseWhileCuttingSwitchesToThePearl() {
        item(2, ItemIds.PEARL, 16);
        cutTicks = 41;
        trapped(true);
        for (int i = 0; i < 8; i++) tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
        tntIn(20);
        for (int i = 0; i < 20 && skill.branch() == WebEscape.Branch.CUT; i++) tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch(), "switched before the blast");
        Snapshot.BlastView.Explosive tnt = s.blast.list.get(0);
        long left = tnt.ticks - (s.tick - tnt.frame);
        assertTrue(left > 10, "switched with time to throw: " + left);
    }

    /** 头顶的锤手推演会砸到自己：慢拆和倒水都来不及，扔珍珠；快拆够用时砍；头脚都在网里（近战打不进来）时不为它扔 */
    @Test
    void diveBeforeTheCutFinishesPearlsOtherwiseCuts() {
        item(1, ItemIds.WATER_BUCKET, 1);
        item(2, ItemIds.PEARL, 16);
        cutTicks = 41;
        diveFrom(60);
        assertEquals(WebEscape.Branch.PEARL, episode());
        cutTicks = 1;
        habits.put("webEscape.water", 0.0);
        s.threats.clear();
        diveFrom(60);
        assertEquals(WebEscape.Branch.CUT, episode());
        cutTicks = 41;
        s.threats.clear();
        diveFrom(60);
        trapped(true);
        s.web.headWeb = s.web.feetWeb = true;
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
    }

    /** 只剩 1 颗珍珠、没有危险、没剑没水：不扔，交回寻路；同样 1 颗、TNT 站着挨会死：扔 */
    @Test
    void theLastPearlIsKeptUnlessStayingKills() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
        item(2, ItemIds.PEARL, 1);
        for (int i = 0; i < 40; i++) assertNotEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        assertEquals(0, skill.chosen[2]);
        s.tick += 20;
        tntIn(20);
        tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
    }

    /** 珍珠出了网，路又穿回同一片网：不连扔，交回寻路走出去；别处的网照样可以扔 */
    @Test
    void trappedAgainInTheSameWebAfterPearlingOutDoesNotPearlAgain() {
        aimPearl();
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        s.inv.counts.put(ItemIds.PEARL, 15);
        tick();
        s.self.pos = new Vec3(4.5, 0, 0.5);
        s.self.eye = new Vec3(4.5, 1.62, 0.5);
        trapped(false);
        tick();
        assertEquals(1, skill.done[2]);
        s.self.pos = new Vec3(0.5, 0, 0.5);
        s.self.eye = new Vec3(0.5, 1.62, 0.5);
        trapped(true);
        int clicks = 0;
        for (int i = 0; i < 400; i++) if (get(tick(), Channel.MOUSE_R) == Button.CLICK) clicks++;
        assertEquals(0, clicks, "back in the same web: walk, do not pearl again");
        assertEquals(1, skill.chosen[2]);
        trapped(false);
        tick();
        s.self.pos = new Vec3(20.5, 0, 0.5);
        s.self.eye = new Vec3(20.5, 1.62, 0.5);
        trapped(true);
        s.web.cutCell = new Vec3(20, 1, 0);
        tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch(), "another web: the pearl is a choice again");
    }

    /** 珍珠落进另一张网之后这次被困里不连扔；紫颂果吃不完（超时）也不再吃第二次 */
    @Test
    void chorusTimeoutIsNotRetriedAndThePearlStaysDown() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
        item(2, ItemIds.PEARL, 16);
        List<Intent> t1 = tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
        Aim look = (Aim) get(t1, Channel.LOOK);
        Vec3 d = look.at().sub(s.self.eye);
        s.self.yaw = (float) Ballistics.yawTo(d.x(), d.z());
        s.self.pitch = (float) Ballistics.pitchTo(d.x(), d.y(), d.z());
        s.inv.selected = 2;
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        s.inv.counts.put(ItemIds.PEARL, 15);
        tick();
        s.self.pos = new Vec3(4.5, 0, 0.5);
        s.self.eye = new Vec3(4.5, 1.62, 0.5);
        tick();
        assertEquals(1, skill.failed[2], "landed in another web");
        item(3, ItemIds.CHORUS_FRUIT, 8);
        int holds = 0, gaveUp = -1, again = -1;
        for (int i = 0; i < 200 && again < 0; i++) {
            List<Intent> t = tick();
            assertNotEquals(Button.CLICK, get(t, Channel.MOUSE_R), "no pearl right after one landed in a web");
            if (gaveUp < 0 && get(t, Channel.MOUSE_R) == Button.HOLD) holds++;
            if (gaveUp < 0 && skill.failed[3] == 1) gaveUp = i;
            if (gaveUp >= 0 && skill.chosen[2] + skill.chosen[3] > 2) again = i;
        }
        assertTrue(holds > 0 && gaveUp >= 0 && holds <= P.chorusEat() + 12, "ate once, then gave up: " + holds);
        // 失败的折扣随时间回升（不永久停手），但不是马上再来：odds 过 walkOut 那条线之前不重试
        assertTrue(again < 0 || again - gaveUp >= P.retryHalf() / 4, "retried " + (again - gaveUp) + " ticks after giving up");
    }

    /** 砍不动才扔珍珠；落点又是网就不在这次被困里再扔 */
    @Test
    void pearlAfterTheCutFailsAndNotRethrownAfterLandingInWeb() {
        item(2, ItemIds.PEARL, 16);
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
        cutting = false;
        tick();
        assertEquals(1, skill.failed[0]);
        List<Intent> t1 = tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch(), "cut failed: pearl");
        Aim look = (Aim) get(t1, Channel.LOOK);
        Vec3 d = look.at().sub(s.self.eye);
        s.self.yaw = (float) Ballistics.yawTo(d.x(), d.z());
        s.self.pitch = (float) Ballistics.pitchTo(d.x(), d.y(), d.z());
        s.inv.selected = 2;
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        s.inv.counts.put(ItemIds.PEARL, 15);
        s.self.itemCooldowns.put(ItemIds.PEARL, 20);
        tick();
        s.self.pos = new Vec3(4.5, 0, 0.5);
        s.self.eye = new Vec3(4.5, 1.62, 0.5);
        s.self.itemCooldowns.clear();
        tick();
        assertEquals(1, skill.failed[2], "landed in another web");
        int clicks = 0;
        for (int i = 0; i < 100; i++) if (get(tick(), Channel.MOUSE_R) == Button.CLICK) clicks++;
        assertEquals(0, clicks, "no second pearl in the same trap");
        assertEquals(1, skill.chosen[2]);
        assertNull(skill.branch());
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
        assertNull(skill.branch(), "the only way just failed here: not again at once");
    }

    /** (USE, 珍珠) 失败退避：同一格、没剑没水，退避期内不重扔、过了就扔；换了一格立刻可扔（backoff_audit_1207 §6.3 H5） */
    @Test
    void pearlBackOffEndsAfterAWhileOrInAnotherCell() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
        item(2, ItemIds.PEARL, 16);
        fails.record(AtomFailMemory.Kind.USE, WebEscape.PEARL_KEY, WebEscape.pearlPremise(s), (int) s.tick);
        for (int i = 0; i < 10; i++) tick();
        assertEquals(0, skill.chosen[2], "right after a failed pearl here");
        for (int i = 0; i < 400 && skill.chosen[2] == 0; i++) tick();
        assertEquals(1, skill.chosen[2], "the back-off ends");
        skill = new WebEscape(o -> true, () -> false, terrain, P, null);
        fails.record(AtomFailMemory.Kind.USE, WebEscape.PEARL_KEY, WebEscape.pearlPremise(s), (int) s.tick);
        s.self.pos = s.self.pos.add(new Vec3(2, 0, 0));
        s.self.eye = s.self.eye.add(new Vec3(2, 0, 0));
        tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch(), "another cell: retry now");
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
        assertEquals(WebEscape.Branch.CUT, skill.branch(), "shears in the pack are a cutting tool");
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

    // ---- 效用选法的闭环（design/web_play.md §1.7）：初选、重算同一个比较，不出手始终是候选 ----

    void tntAt(double x, int ticks) {
        tntIn(ticks);
        Snapshot.BlastView.Explosive e = s.blast.list.get(s.blast.list.size() - 1);
        e.pos = e.centre = new Vec3(x, 0, 0.5);
    }

    void noSword() {
        clearSlot(0);
        s.inv.slots.remove("#sword");
    }

    /** 砍到一半剑没了：剩下的珍珠不值得（只剩 1 颗、没危险），停手交给寻路，不扔 */
    @Test
    void aToolLostMidCutDoesNotFallIntoAWorthlessPearl() {
        item(2, ItemIds.PEARL, 1);
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
        noSword();
        cutTicks = 0;
        trapped(true);
        int clicks = 0;
        for (int i = 0; i < 20; i++) if (get(tick(), Channel.MOUSE_R) == Button.CLICK) clicks++;
        assertEquals(0, clicks);
        assertEquals(0, skill.chosen[2]);
        assertNull(skill.branch());
    }

    /** TNT 在西边：往东扔（离爆心更远的那个扔法），不往西 */
    @Test
    void theThrowAwayFromTheBlastIsTheOneTaken() {
        noSword();
        item(2, ItemIds.PEARL, 16);
        tntAt(-2.5, 20);
        List<Intent> t1 = tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
        Vec3 d = ((Aim) get(t1, Channel.LOOK)).at().sub(s.self.eye);
        assertTrue(d.x() > 0, "thrown east, away from the blast: " + d);
    }

    /** 9 血：传送 5 点加落点挨炸会死，珍珠不扔，吃紫颂果 */
    @Test
    void thePearlsOwnDamageCountsTowardDeath() {
        noSword();
        s.self.hp = 9;
        item(2, ItemIds.PEARL, 16);
        item(3, ItemIds.CHORUS_FRUIT, 8);
        tntAt(3.5, 40);
        tick();
        assertEquals(WebEscape.Branch.CHORUS, skill.branch());
    }

    /** 站地开砍，砍到一半脚下没了（悬空慢拆）、身边落下 20 tick 的 TNT：按此刻姿态重算，改扔珍珠 */
    @Test
    void aPostureChangeMidCutIsSeenByTheReconsider() {
        item(2, ItemIds.PEARL, 16);
        trapped(true);
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
        for (int i = 0; i < 9; i++) tick();
        cutTicks = 41;
        trapped(true);
        tntAt(3.5, 20);
        for (int i = 0; i < P.reconsider() && skill.branch() == WebEscape.Branch.CUT; i++) tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
    }

    /** 锤手第 20 tick 砸到，砍网第 19 tick 才出来：出来也跑不出锤的范围，扔珍珠 */
    @Test
    void aMaceLandingRightAfterTheCutStillHits() {
        item(2, ItemIds.PEARL, 16);
        diveFrom(40);
        assertEquals(WebEscape.Branch.PEARL, episode());
    }

    /** 倒水格每 5 tick 时有时无：换做法越来越难，30 tick 内至多换 3 次 */
    @Test
    void aFlickeringOptionDoesNotKeepSwitching() {
        meleeNextToMaceWielder();
        cutTicks = 41;
        item(1, ItemIds.WATER_BUCKET, 1);
        trapped(true);
        for (int i = 0; i < 30; i++) {
            boolean water = i / 5 % 2 == 0;
            s.web.waterCell = water ? new Vec3(0, 2, 0) : null;
            s.web.waterAim = water ? new Vec3(0.5, 0, 0.5) : null;
            tick();
        }
        assertTrue(skill.chosen[0] + skill.chosen[1] <= 4, "starts and switches: " + skill.chosen[0] + " + " + skill.chosen[1]);
    }

    /** 水已倒下时进了近战：不在这一 tick 换做法（换了也出不了手），水照等、不丢桶 */
    @Test
    void pouredWaterIsNotAbandonedOnATickThatCannotAct() {
        item(1, ItemIds.WATER_BUCKET, 1);
        item(2, ItemIds.PEARL, 16);
        habits.put("webEscape.cut", 0.0);
        tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch());
        s.inv.selected = 1;
        s.web.waterAimed = true;
        tick();
        clearSlot(1);
        item(1, ItemIds.BUCKET, 1);
        s.web.waterPlaced = true;
        tick();
        assertEquals(1, skill.poured);
        fight = true;
        tntAt(3.5, 20);
        for (int i = 0; i < 10; i++) tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch());
        assertEquals(0, skill.lost);
    }

    /** 吃紫颂果吃到一半进了近战：超时照算，不卡在 CHORUS */
    @Test
    void chorusTimesOutEvenWhileFighting() {
        noSword();
        item(3, ItemIds.CHORUS_FRUIT, 8);
        tick();
        assertEquals(WebEscape.Branch.CHORUS, skill.branch());
        fight = true;
        for (int i = 0; i < P.chorusEat() + 12; i++) tick();
        assertEquals(1, skill.failed[3]);
        assertFalse(skill.busy());
    }

    /** 泡在岩浆里：等珍珠冷却期间就会烧死的不等（交回游上岸）；够活的扔；等的过程中血掉到撑不到冷却结束就放手 */
    @Test
    void lavaPearlIsOnlyAwaitedWhileItCanBeSurvived() {
        noSword();
        item(2, ItemIds.PEARL, 16);
        trapped(false);
        s.web.trapped = s.web.lava = true;
        s.self.hp = 8;
        s.self.itemCooldowns.put(ItemIds.PEARL, 20);
        tick();
        assertNull(skill.branch(), "20 ticks of lava at 8 HP: swim");
        assertTrue(skill.lavaGaveUp(s.tick));
        skill = new WebEscape(o -> true, () -> false, terrain, P, null);
        s.self.hp = 20;
        s.self.itemCooldowns.put(ItemIds.PEARL, 6);
        tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
        s.self.hp = 3;
        tick();
        assertNull(skill.branch(), "cannot outlast the cooldown any more");
    }

    @Test
    void chorusOnlyInThePackIsFetched() {
        noSword();
        s.inv.packSlots.put(ItemIds.CHORUS_FRUIT, 20);
        tick();
        assertEquals(WebEscape.Branch.CHORUS, skill.branch());
        assertEquals(ItemIds.CHORUS_FRUIT, skill.moveItem(new SkillContext(s, null, null, h, null, rng, 0, fails)));
    }

    /** 习惯 0 不挡唯一的生路：TNT 站着挨会死、珍珠能躲开时照扔 */
    @Test
    void aZeroHabitDoesNotBlockTheOnlyWayToLive() {
        noSword();
        item(2, ItemIds.PEARL, 16);
        habits.put("webEscape.pearl", 0.0);
        tntAt(3.5, 20);
        tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
    }

    /** 倒水格还在倒水失败记忆里（执行器不会去点）：不选倒水 */
    @Test
    void waterAtARememberedFailedCellIsNotChosen() {
        noSword();
        item(1, ItemIds.WATER_BUCKET, 1);
        fails.fail(AtomFailMemory.Kind.PLACE, WebEscape.key(new Vec3(0, 2, 0)), (int) s.tick + 200);
        for (int i = 0; i < 5; i++) tick();
        assertEquals(0, skill.chosen[1]);
        assertEquals(0, skill.failed[1]);
    }

    // ---- 第四轮：执行的扔法与评分同源、脱网后的位置、会不会死单独判、失败折扣随时间回升 ----

    void alignTo(List<Intent> t) {
        Vec3 d = ((Aim) get(t, Channel.LOOK)).at().sub(s.self.eye);
        s.self.yaw = (float) Ballistics.yawTo(d.x(), d.z());
        s.self.pitch = (float) Ballistics.pitchTo(d.x(), d.y(), d.z());
        s.inv.selected = s.inv.slotOf(ItemIds.PEARL);
    }

    /** 等冷却时朝瞄的方向冒出一颗 TNT：重算换了扔法，真正扔出去的是新的那个（不是旧方向） */
    @Test
    void theThrowRetargetsWhenTheBlastAppearsDuringCooldown() {
        noSword();
        item(2, ItemIds.PEARL, 16);
        s.self.itemCooldowns.put(ItemIds.PEARL, 6);
        List<Intent> t = tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
        Vec3 first = skill.aimed().teleport().sub(s.self.pos);
        Vec3 side = new Vec3(first.x(), 0, first.z()).scale(3 / first.horizontalLength());
        tntIn(30);
        s.blast.list.get(0).pos = s.blast.list.get(0).centre = s.self.pos.add(side);
        Button click = null;
        for (int i = 0; i < 20 && click != Button.CLICK; i++) {
            int cd = s.self.itemCooldowns.getOrDefault(ItemIds.PEARL, 0) - 1;
            if (cd > 0) s.self.itemCooldowns.put(ItemIds.PEARL, cd);
            else s.self.itemCooldowns.remove(ItemIds.PEARL);
            alignTo(t);
            t = tick();
            click = (Button) get(t, Channel.MOUSE_R);
        }
        assertEquals(Button.CLICK, click);
        Vec3 to = skill.aimed().teleport().sub(s.self.pos);
        assertTrue(to.x() * side.x() + to.z() * side.z() < 0, "thrown away from the new blast: " + to + " blast at " + side);
    }

    /** 对准以后路上多了一堵墙：此刻的弹道落不到评过的位置，不扔 */
    @Test
    void noClickWhenTheTrajectoryNoLongerLandsWhereItWasScored() {
        aimPearl();
        Vec3 to = skill.aimed().teleport();
        int x = (int) Math.floor((s.self.pos.x() + to.x()) / 2), z = (int) Math.floor((s.self.pos.z() + to.z()) / 2);
        terrain.fill(x - 1, 0, z - 1, x + 1, 12, z + 1);
        for (int i = 0; i < 3; i++) assertNotEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
    }

    /** 9 血、东边 3 格 TNT 剩 40 tick：身上那张网砍掉就能往西跑（起点的网不算阻挡），砍；扔珍珠传送 + 爆炸会死，不扔 */
    @Test
    void theWebBeingCutIsNotAnObstacleAfterwards() {
        terrain.webs.add(PearlLandingTerrainTest.Voxels.key(0, 0, 0));
        terrain.webs.add(PearlLandingTerrainTest.Voxels.key(0, 1, 0));
        s.self.hp = 9;
        item(2, ItemIds.PEARL, 16);
        tntIn(40);
        tick();
        assertEquals(WebEscape.Branch.CUT, skill.branch());
    }

    /** 6 血、1 格外的 TNT：传送 5 点加任何落点挨的炸都会死，原地也会死——不扔「死得少一点」的珍珠 */
    @Test
    void aPearlThatStillKillsIsNotThrown() {
        noSword();
        s.self.hp = 6;
        item(2, ItemIds.PEARL, 16);
        tntAt(1.5, 20);
        for (int i = 0; i < 20; i++) assertNotEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        assertEquals(0, skill.chosen[2]);
    }

    /** 原地不会被砸的俯冲者，换到落点会砸到：挑的扔法在每个俯冲者那里都不挨锤 */
    @Test
    void everyDiverIsCheckedAtTheLandingSpot() {
        noSword();
        item(2, ItemIds.PEARL, 16);
        Snapshot.ThreatView dive = new Snapshot.ThreatView();
        dive.id = 7;
        dive.pos = new Vec3(4.5, 40, 0.5);
        dive.vel = new Vec3(-0.85, -1.5, 0);
        dive.visible = true;
        dive.mainHandClass = "mace";
        dive.frame = s.tick;
        s.threats.add(dive);
        tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
        assertNull(io.github.noncontextual.playerecho.brain.core.BurstThreat.smash(s, dive, skill.aimed().teleport(), Vec3.ZERO, true),
                "lands where the dive hits: " + skill.aimed().teleport());
    }

    /** 上一颗珍珠成功出网、又回到同一片网：没危险不再扔（路会穿回来），TNT 赶在慢拆之前到就照扔——成功不算失败 */
    @Test
    void returningAfterASuccessfulPearlStillPearlsFromABlast() {
        aimPearl();
        sword(0);
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        s.inv.counts.put(ItemIds.PEARL, 15);
        tick();
        s.self.pos = new Vec3(4.5, 0, 0.5);
        s.self.eye = new Vec3(4.5, 1.62, 0.5);
        trapped(false);
        tick();
        assertEquals(1, skill.done[2]);
        s.tick += 40;
        s.self.pos = new Vec3(0.5, 0, 0.5);
        s.self.eye = new Vec3(0.5, 1.62, 0.5);
        s.self.hp = 15;
        s.self.onGround = false;
        cutTicks = 51;
        trapped(true);
        tntAt(3.5, 20);
        tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
    }

    /** 5 血时传送会死、没有候选；回到 6 血后重新枚举，扔 */
    @Test
    void theThrowListIsRebuiltWhenHealthChanges() {
        noSword();
        item(2, ItemIds.PEARL, 16);
        s.self.hp = 5;
        tick();
        assertNull(skill.branch());
        s.self.hp = 6;
        for (int i = 0; i < 20 && skill.branch() == null; i++) tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
    }

    /** 倒水格每 15 tick 只出现 5 tick：经「不出手」再开始也越来越难，开始不算推进（看门狗看得见这是空转） */
    @Test
    void restartsThroughNoneAreBoundedAndAreNotProgress() {
        noSword();
        item(1, ItemIds.WATER_BUCKET, 1);
        for (int i = 0; i < 300; i++) {
            boolean water = i % 15 < 5;
            s.web.waterCell = water ? new Vec3(0, 2, 0) : null;
            s.web.waterAim = water ? new Vec3(0.5, 0, 0.5) : null;
            tick();
        }
        assertTrue(skill.chosen[1] <= 10, "water starts: " + skill.chosen[1]);
        assertEquals(0, skill.progress(), "nothing poured, nothing cut");
    }

    /** 砍两次都没砍动：过一阵照样再砍（折扣随时间回升，不永久停手） */
    @Test
    void twoFailedCutsAreRetriedLater() {
        cutting = false;
        for (int i = 0; i < 400 && skill.failed[0] < 2; i++) tick();
        assertEquals(2, skill.failed[0]);
        cutting = true;
        fails.clear(AtomFailMemory.Kind.DIG);
        int before = skill.chosen[0];
        for (int i = 0; i < 300 && skill.chosen[0] == before; i++) tick();
        assertTrue(skill.chosen[0] > before, "cut again");
    }

    /** 紫颂果刚吃就被近战打断 24 tick，解除时 TNT 只剩 15 tick：剩余吃的时间按真实进度算（还要整口），改扔珍珠 */
    @Test
    void anInterruptedChorusCountsTheWholeBiteAgain() {
        noSword();
        item(2, ItemIds.PEARL, 16);
        item(3, ItemIds.CHORUS_FRUIT, 8);
        habits.put("webEscape.pearl", 0.0);
        s.self.itemCooldowns.put(ItemIds.PEARL, 1);
        tick();
        s.self.itemCooldowns.remove(ItemIds.PEARL);
        assertEquals(WebEscape.Branch.CHORUS, skill.branch());
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.CHORUS_FRUIT;
        tick();
        s.self.usingItem = false;
        s.self.activeItem = null;
        fight = true;
        for (int i = 0; i < 24; i++) tick();
        fight = false;
        tntAt(3.5, 15);
        for (int i = 0; i < 3 && skill.branch() != WebEscape.Branch.PEARL; i++) tick();
        assertEquals(WebEscape.Branch.PEARL, skill.branch());
    }

    /** 水已倒下、珍珠只在背包主区：这一 tick 扔不出去，不弃水 */
    @Test
    void pouredWaterIsNotDroppedForAPearlThatIsStillInThePack() {
        noSword();
        item(1, ItemIds.WATER_BUCKET, 1);
        tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch());
        s.inv.selected = 1;
        s.web.waterAimed = true;
        tick();
        clearSlot(1);
        item(1, ItemIds.BUCKET, 1);
        s.web.waterPlaced = true;
        tick();
        assertEquals(1, skill.poured);
        s.inv.packSlots.put(ItemIds.PEARL, 20);
        s.inv.counts.put(ItemIds.PEARL, 16);
        tntAt(3.5, 20);
        for (int i = 0; i < 10; i++) tick();
        assertEquals(WebEscape.Branch.WATER, skill.branch());
        assertEquals(0, skill.lost);
    }

    /** 紫颂果只在副手：主手吃不到、统一前奏也不取，不是候选 */
    @Test
    void chorusOnlyInTheOffhandIsNotACandidate() {
        noSword();
        s.inv.offhand = ItemIds.CHORUS_FRUIT;
        s.inv.offhandSelectors.add(ItemIds.CHORUS_FRUIT);
        s.inv.counts.put(ItemIds.CHORUS_FRUIT, 8);
        for (int i = 0; i < 10; i++) tick();
        assertEquals(0, skill.chosen[3]);
    }

    /** 每种做法单独带它的工具都满足 WEB_TOOLS（加了做法忘了改挂载可行性会红） */
    @Test
    void everyBranchToolSatisfiesTheMountClaim() {
        Map<WebEscape.Branch, String> tool = Map.of(WebEscape.Branch.CUT, ItemIds.SWORD, WebEscape.Branch.WATER, ItemIds.WATER_BUCKET,
                WebEscape.Branch.PEARL, ItemIds.PEARL, WebEscape.Branch.CHORUS, ItemIds.CHORUS_FRUIT);
        for (WebEscape.Branch b : WebEscape.Branch.values()) {
            Snapshot only = new Snapshot();
            assertNotNull(tool.get(b), b.name());
            only.inv.slots.put(tool.get(b), 0);
            assertTrue(io.github.noncontextual.playerecho.brain.SkillClaims.Item.WEB_TOOLS.has.test(only), b.name());
        }
    }

    @Test void deferredPickupReleasesHandsAndCannotRenewItsDeadline() {
        item(1, ItemIds.WATER_BUCKET, 1);
        habits.put("webEscape.cut", 0.0);
        habits.put("webEscape.pearl", 0.0);
        tick();
        s.inv.selected = 1;
        s.web.waterAimed = true;
        assertEquals(Button.CLICK, get(tick(), Channel.MOUSE_R));
        clearSlot(1);
        item(1, ItemIds.BUCKET, 1);
        s.web.waterPlaced = s.web.feetWeb = true;
        s.web.source = new Vec3(0, 2, 0);
        skill.selfNet(snapshot -> true);
        for (int i = 0; i <= P.pickupPatience() + 2; i++) {
            assertTrue(tick().isEmpty());
            assertFalse(skill.busy());
        }
        assertEquals(1, skill.poured);
        assertEquals(1, skill.lost);
        assertNull(skill.pouring());
        skill.selfNet(snapshot -> false);
        assertTrue(skill.feasible(new SkillContext(s, null, null, h, null, rng, 0, fails)));
    }

    @Test void protectedFeetYieldUntilCoverEnds() {
        trapped(true);
        s.web.feetWeb = true;
        skill.selfNet(snapshot -> !snapshot.web.headWeb);
        var c = new SkillContext(s, null, null, h, null, rng, 0, fails);
        assertFalse(skill.feasible(c));
        assertFalse(skill.maintains(c));
        assertNull(skill.moveItem(c));
        assertTrue(tick().isEmpty());
        s.web.headWeb = true;
        assertTrue(skill.feasible(c));
        s.web.headWeb = false;
        s.web.lava = true;
        assertTrue(skill.feasible(c));
    }
}
