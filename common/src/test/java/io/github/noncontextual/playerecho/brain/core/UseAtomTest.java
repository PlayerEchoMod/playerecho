package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** use 原子（atoms_framework §2 / §5 第 2 步）：前提 / 节奏 / 效果 / 失败，加容器守卫规则 */
class UseAtomTest {
    private static final String APPLE = ItemIds.GOLDEN_APPLE, BEEF = "minecraft:cooked_beef", POTION = "#splashInvisibility";
    private final TestOwner owner = new TestOwner(Band.MAIN, 0);
    private final List<AtomResult> results = new ArrayList<>();

    private static Snapshot snap() {
        Snapshot s = new Snapshot();
        s.self.hp = 10;
        s.self.maxHp = 20;
        s.self.food = 20;
        s.inv.slots.put("#heal", 2);
        s.inv.slots.put("#food", 8);
        s.inv.slots.put(POTION, 4);
        s.inv.offhand = ItemIds.SHIELD;
        return s;
    }

    private static void eating(Snapshot s, String item) {
        s.self.usingItem = true;
        s.self.activeConsumable = true;
        s.self.activeItem = item;
    }

    private static void idle(Snapshot s) {
        s.self.usingItem = false;
        s.self.activeConsumable = false;
        s.self.activeItem = null;
    }

    // ---------------- 前提 ----------------

    @Test
    void premiseNoItemCooldownNotNeeded() {
        Snapshot s = snap();
        s.inv.slots.remove("#heal");
        ItemUse a = ItemUse.consume(false, APPLE::equals, results::add);
        assertNull(a.tick(s, owner, () -> "#heal", true), "快捷栏没有：不按");
        assertEquals(AtomResult.premiseLost("noItem"), a.result());
        assertEquals(List.of(AtomResult.premiseLost("noItem")), results, "结果只回一次");

        s = snap();
        s.inv.hotbarItems[8] = BEEF;
        s.self.itemCooldowns.put(BEEF, 1);
        ItemUse cd = ItemUse.consume(false, BEEF::equals, null);
        assertNull(cd.tick(s, owner, () -> "#food", true));
        assertEquals(AtomResult.premiseLost("cooldown"), cd.result());

        s = snap();
        s.self.hp = 20;
        ItemUse full = ItemUse.consume(false, BEEF::equals, null);
        assertNull(full.tick(s, owner, () -> "#food", true), "满血满饥饿：牛排不需要吃");
        assertEquals(AtomResult.premiseLost("notNeeded"), full.result());
        ItemUse apple = ItemUse.consume(false, APPLE::equals, null);
        assertNotNull(apple.tick(s, owner, () -> "#heal", true), "金苹果原版随时可吃（补吸收）");

        s = snap();
        s.inv.offhand = null;
        assertEquals("noShield", ItemUse.blockPremise(s));
        s.inv.offhand = ItemIds.SHIELD;
        s.self.itemCooldowns.put(ItemIds.SHIELD, 1);
        assertEquals("cooldown", ItemUse.blockPremise(s));
        ItemUse shield = ItemUse.block(null);
        assertNull(shield.tick(s, owner, null, true));
        assertEquals(AtomResult.premiseLost("cooldown"), shield.result());
    }

    @Test
    void crosshairGuardIsReportedNotAPremiseFailure() {
        Snapshot s = snap();
        s.self.crosshairInteractive = true;
        ItemUse a = ItemUse.consume(false, APPLE::equals, null);
        Intent press = a.tick(s, owner, () -> "#heal", true);
        assertNotNull(press);
        assertTrue(a.guarded());
        assertFalse(press.has(Channel.SNEAK), "潜行由输入层按守卫规则补，不进申请捆");
    }

    @Test
    void guardRule() {
        int[] probes = {0};
        assertEquals(ItemUse.Guard.NONE, ItemUse.guard(false, false, () -> { probes[0]++; return true; }, false), "不右键");
        assertEquals(ItemUse.Guard.NONE, ItemUse.guard(true, true, () -> { probes[0]++; return true; }, false), "本意就是开这个方块");
        assertEquals(0, probes[0], "前两条不成立时不射线");
        assertEquals(ItemUse.Guard.NONE, ItemUse.guard(true, false, () -> false, false));
        assertEquals(ItemUse.Guard.SNEAK_DEFER, ItemUse.guard(true, false, () -> true, false), "没在潜行：先按潜行，右键推迟一 tick");
        assertEquals(ItemUse.Guard.SNEAK, ItemUse.guard(true, false, () -> true, true));
    }

    // ---------------- 节奏 ----------------

    @Test
    void consumeCannotWaitForeverForReleaseOrFrozenUse() {
        Snapshot s = snap();
        s.self.usingItem = true;
        ItemUse free = ItemUse.consume(true, APPLE::equals, null);
        assertNotNull(free.tick(s, owner, null, true));
        s.tick += Arbiter.SHIELD_HOLD_MAX + 2;
        assertNull(free.tick(s, owner, null, true));
        assertEquals(AtomResult.failed("releaseTimeout"), free.result());

        idle(s);
        ItemUse hold = ItemUse.consume(false, APPLE::equals, null);
        hold.tick(s, owner, () -> "#heal", true);
        eating(s, APPLE);
        s.self.useLeft = 40;
        assertNotNull(hold.tick(s, owner, null, true));
        s.tick += 39;
        assertNotNull(hold.tick(s, owner, null, true));
        s.tick += 3;
        assertNull(hold.tick(s, owner, null, true));
        assertEquals(AtomResult.failed("consumeTimeout"), hold.result());
    }

    @Test
    void consumeFreesHandThenPressesOneBundleThenHolds() {
        Snapshot s = snap();
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.SHIELD;
        ItemUse a = ItemUse.consume(true, APPLE::equals, null);
        Intent free = a.tick(s, owner, () -> "#heal", true);
        assertEquals(Button.RELEASE, free.get(Channel.MOUSE_R));
        assertFalse(free.has(Channel.HOTBAR), "腾手那一 tick 只松右键");
        assertEquals(ItemUse.Phase.FREE, a.phase());

        idle(s);
        Intent press = a.tick(s, owner, () -> "#heal", true);
        assertEquals("#heal", press.get(Channel.HOTBAR));
        assertEquals(Button.HOLD, press.get(Channel.MOUSE_R));
        assertEquals(ItemUse.Phase.CONFIRM, a.phase());

        a.denied();
        assertEquals(ItemUse.Phase.PRESS, a.phase(), "按下捆被拒：退回按下");
        a.tick(s, owner, () -> "#heal", true);

        eating(s, APPLE);
        Intent hold = a.tick(s, owner, () -> "#heal", true);
        assertEquals(ItemUse.Phase.HOLD, a.phase());
        assertEquals(new HotbarSlot(0), hold.get(Channel.HOTBAR), "按住同捆申请当前格（AC-HOTBAR-1）");
        assertEquals(Button.HOLD, hold.get(Channel.MOUSE_R));
        assertEquals(APPLE, a.active());
        assertNull(a.result());
    }

    @Test
    void tossPressesEveryTickClicksOnlyWhenTriggered() {
        Snapshot s = snap();
        ItemUse a = ItemUse.toss(POTION, x -> x.self.splashUses, 40, null);
        Intent aim = a.tick(s, owner, () -> new HotbarSlot(4), false);
        assertEquals(HotbarSlot.locked(4), aim.get(Channel.HOTBAR), "SHORT1211 §3: a throw locks its slot");
        assertEquals(Button.RELEASE, aim.get(Channel.MOUSE_R), "没对准：只切格");
        Intent click = a.tick(s, owner, () -> new HotbarSlot(4), true);
        assertEquals(Button.CLICK, click.get(Channel.MOUSE_R));
        assertEquals(ItemUse.Phase.WAIT, a.phase());
        assertNull(a.tick(s, owner, () -> new HotbarSlot(4), true), "扔过一次就不再按");
    }

    @Test
    void blockHoldsEveryTick() {
        Snapshot s = snap();
        ItemUse a = ItemUse.block(null);
        for (int t = 0; t < 10; t++) {
            Intent it = a.tick(s, owner, null, true);
            assertEquals(Button.HOLD, it.get(Channel.MOUSE_R));
            assertFalse(it.has(Channel.HOTBAR), "副手盾不切格");
            assertTrue(it.keepsSelection);
        }
    }

    // ---------------- 效果 ----------------

    @Test
    void consumeDoneOnlyWhenVanillaAteIt() {
        Snapshot s = snap();
        ItemUse a = ItemUse.consume(false, APPLE::equals, results::add);
        a.tick(s, owner, () -> "#heal", true);
        eating(s, APPLE);
        for (int t = 0; t < 31; t++) assertNotNull(a.tick(s, owner, () -> "#heal", true));
        idle(s);
        s.self.ate = APPLE;
        assertNull(a.tick(s, owner, () -> "#heal", true));
        assertEquals(List.of(AtomResult.DONE), results);
    }

    /** USEDONE1212：吃完那一 tick 原版已接着开下一口（快照仍在吃同一件），按 ate 判这一口吃完、不再按住 */
    @Test
    void consumeDoneWhenVanillaAteItEvenIfTheNextBiteAlreadyStarted() {
        Snapshot s = snap();
        ItemUse a = ItemUse.consume(false, APPLE::equals, results::add);
        a.tick(s, owner, () -> "#heal", true);
        eating(s, APPLE);
        for (int t = 0; t < 31; t++) assertNotNull(a.tick(s, owner, () -> "#heal", true));
        s.self.ate = APPLE;
        assertNull(a.tick(s, owner, () -> "#heal", true), "next bite already under way: stop holding");
        assertEquals(List.of(AtomResult.DONE), results);
    }

    @Test
    void blockDoneWhenRaisedForBlockDelay() {
        Snapshot s = snap();
        ItemUse a = ItemUse.block(null);
        a.tick(s, owner, null, true);
        s.self.usingItem = true;
        s.self.activeItem = ItemIds.SHIELD;
        for (int t = 1; t < Arbiter.SHIELD_DELAY; t++) {
            s.self.useTicks = t;
            a.tick(s, owner, null, true);
            assertNull(a.result(), "举起不满 blockDelay 还不挡");
        }
        s.self.useTicks = Arbiter.SHIELD_DELAY;
        assertNotNull(a.tick(s, owner, null, true), "进入格挡后照按");
        assertEquals(AtomResult.DONE, a.result());
    }

    @Test
    void tossDoneWhenUseStatRises() {
        Snapshot s = snap();
        ItemUse a = ItemUse.toss(POTION, x -> x.self.splashUses, 40, null);
        a.tick(s, owner, () -> new HotbarSlot(4), true);
        s.tick++;
        a.tick(s, owner, null, false);
        assertNull(a.result());
        s.tick++;
        s.self.splashUses++;
        assertTrue(a.thrown(s));
        a.tick(s, owner, null, false);
        assertEquals(AtomResult.DONE, a.result());
    }

    // ---------------- 失败 ----------------

    @Test
    void consumeNotStartedOrWrongItemFails() {
        Snapshot s = snap();
        ItemUse a = ItemUse.consume(false, APPLE::equals, null);
        a.tick(s, owner, () -> "#heal", true);
        assertNull(a.tick(s, owner, () -> "#heal", true));
        assertEquals(AtomResult.failed("notStarted"), a.result(), "按下后下一 tick 没在吃");

        ItemUse b = ItemUse.consume(false, APPLE::equals, null);
        b.tick(s, owner, () -> "#heal", true);
        eating(s, BEEF);
        b.tick(s, owner, () -> "#heal", true);
        assertEquals(AtomResult.failed("notStarted"), b.result(), "在吃的不是要的那种");
        assertNull(b.active());
    }

    @Test
    void consumeStoppedWithoutEatingIsBroken() {
        Snapshot s = snap();
        ItemUse a = ItemUse.consume(false, APPLE::equals, null);
        a.tick(s, owner, () -> "#heal", true);
        eating(s, APPLE);
        a.tick(s, owner, () -> "#heal", true);
        idle(s);
        a.tick(s, owner, () -> "#heal", true);
        assertEquals(AtomResult.failed("broken"), a.result());
        assertEquals(APPLE, a.active());
    }

    @Test
    void blockAndTossFailAfterPatience() {
        Snapshot s = snap();
        ItemUse a = ItemUse.block(null);
        a.tick(s, owner, null, true);
        for (int t = 0; t <= Arbiter.SHIELD_DELAY + 2; t++) a.tick(s, owner, null, true);
        assertEquals(AtomResult.failed("notBlocking"), a.result());

        ItemUse b = ItemUse.toss(POTION, x -> x.self.splashUses, 3, null);
        b.tick(s, owner, () -> new HotbarSlot(4), true);
        s.tick++;
        b.tick(s, owner, null, false);
        b.tick(s, owner, null, false);
        assertNull(b.result());
        s.tick += 2;
        b.tick(s, owner, null, false);
        assertEquals(AtomResult.failed("noThrow"), b.result());
        s.self.splashUses++;
        b.tick(s, owner, null, false);
        assertEquals(AtomResult.failed("noThrow"), b.result(), "结果只给一次");
    }
}
