package io.github.noncontextual.playerecho.brain.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ArbiterTest {
    private final Arbiter arb = new Arbiter();

    private void resolve(long tick, List<Intent> intents, List<TestOwner> planners) {
        arb.resolve(tick, intents, planners);
    }

    @Test
    void higherBandWins() {
        TestOwner reflex = new TestOwner(Band.REFLEX, 5), main = new TestOwner(Band.MAIN, 0);
        Intent a = Intent.of(main).put(Channel.HOTBAR, "#sword");
        Intent b = Intent.of(reflex).put(Channel.HOTBAR, "minecraft:totem_of_undying");
        resolve(0, List.of(a, b), List.of());
        assertEquals("minecraft:totem_of_undying", arb.get(Channel.HOTBAR));
        assertEquals(List.of(a), main.denied);
        assertTrue(reflex.denied.isEmpty());
    }

    @Test
    void bundleIsAtomic() {
        // TotemSwap 拿走 HOTBAR 那一 tick，LungeSwap 的左键必须一起作废，不能拿着图腾格按左键
        TestOwner totem = new TestOwner(Band.REFLEX, 0), lunge = new TestOwner(Band.MAIN, 1);
        Intent t = Intent.of(totem).put(Channel.HOTBAR, "minecraft:totem_of_undying");
        Intent l = Intent.of(lunge).put(Channel.HOTBAR, "#spear").put(Channel.MOUSE_L, Button.CLICK).put(Channel.LOOK, "target");
        resolve(0, List.of(l, t), List.of());
        assertEquals("minecraft:totem_of_undying", arb.get(Channel.HOTBAR));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_L));
        assertNull(arb.get(Channel.LOOK));
        assertEquals(List.of(l), lunge.denied);
        assertEquals(List.of(t), arb.granted());
    }

    @Test
    void crossingBundlesHaveNoHalfWinner() {
        TestOwner a = new TestOwner(Band.REFLEX, 0), b = new TestOwner(Band.MAIN, 1), c = new TestOwner(Band.PARALLEL, 2);
        Intent ia = Intent.of(a).put(Channel.HOTBAR, "#a");
        Intent ib = Intent.of(b).put(Channel.HOTBAR, "#b").put(Channel.MOUSE_L, Button.CLICK);
        Intent ic = Intent.of(c).put(Channel.MOUSE_L, Button.HOLD).put(Channel.JUMP, true);
        resolve(0, List.of(ic, ib, ia), List.of());
        assertEquals("#a", arb.get(Channel.HOTBAR));
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_L));
        assertEquals(Boolean.TRUE, arb.get(Channel.JUMP));
        assertEquals(List.of(ia, ic), arb.granted());
        assertEquals(List.of(ib), b.denied);
    }

    @Test
    void pinnedSlotOnlyReflexCannotCountAsGranted() {
        TestOwner reflex = new TestOwner(Band.REFLEX, 0);
        Intent totem = Intent.of(reflex).put(Channel.HOTBAR, new HotbarSlot(2));
        arb.hotbar(0, v -> ((HotbarSlot) v).slot());
        arb.pin(true, 1);
        resolve(0, List.of(totem), List.of(reflex));
        assertNull(arb.get(Channel.HOTBAR));
        assertTrue(arb.granted().isEmpty(), "a stripped REFLEX request must not mark lastEscapeSkill or suppress the next Fetch");
    }

    @Test
    void unrequestedChannelsGetDefaults() {
        resolve(0, List.of(), List.of());
        assertEquals(Move.NONE, arb.get(Channel.MOVE_PLANAR));
        assertEquals(Boolean.FALSE, arb.get(Channel.JUMP));
        assertEquals(Boolean.FALSE, arb.get(Channel.SPRINT));
        assertEquals(Boolean.FALSE, arb.get(Channel.SNEAK));
        assertNull(arb.get(Channel.LOOK));
        assertNull(arb.get(Channel.HOTBAR));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_L));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R));
    }

    @Test
    void sameBandOrdersBySubPriorityThenRegistration() {
        TestOwner low = new TestOwner(Band.PARALLEL, 0, 0), high = new TestOwner(Band.PARALLEL, 1, 9);
        resolve(0, List.of(Intent.of(low).put(Channel.SNEAK, true), Intent.of(high).put(Channel.SNEAK, false)), List.of());
        assertEquals(Boolean.FALSE, arb.get(Channel.SNEAK));

        TestOwner first = new TestOwner(Band.PARALLEL, 0, 1), second = new TestOwner(Band.PARALLEL, 0, 2);
        resolve(1, List.of(Intent.of(second).put(Channel.SNEAK, false), Intent.of(first).put(Channel.SNEAK, true)), List.of());
        assertEquals(Boolean.TRUE, arb.get(Channel.SNEAK));
    }

    @Test
    void unrelatedIntentsOfOneOwnerAllocateSeparately() {
        // Eat 按住右键与 EatMove 的移动拆成两捆：移动被抢不影响右键
        TestOwner eat = new TestOwner(Band.MAIN, 0), strafe = new TestOwner(Band.REFLEX, 1);
        Intent use = Intent.of(eat).put(Channel.MOUSE_R, Button.HOLD);
        Intent move = Intent.of(eat).put(Channel.MOVE_PLANAR, new Move(-1, 0));
        resolve(0, List.of(use, move, Intent.of(strafe).put(Channel.MOVE_PLANAR, new Move(0, 1))), List.of());
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
        assertEquals(new Move(0, 1), arb.get(Channel.MOVE_PLANAR));
        assertEquals(List.of(move), eat.denied);
    }

    private static Intent raise(TestOwner o) {
        return Intent.of(o).put(Channel.MOUSE_R, Button.HOLD);
    }

    @Test
    void plannedAttackReleasesShieldAtTMinus1AndBlocksNewRaise() {
        TestOwner crit = new TestOwner(Band.MAIN, 0), shield = new TestOwner(Band.PARALLEL, 1);
        crit.plan = 100;
        // 从 T−20 举起：11-13 起 T−15 以内不新举
        for (long t = 80; t <= 98; t++) {
            resolve(t, List.of(raise(shield)), List.of(crit));
            assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R), "tick " + t + " 已举着的盾在 T−1 前照常保持");
        }
        resolve(99, List.of(raise(shield)), List.of(crit));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R));
        assertEquals(1, shield.denied.size());
        assertTrue(crit.denied.isEmpty(), "补出的松右键被拒也不回调攻击方");

        Intent hit = Intent.of(crit).put(Channel.MOUSE_L, Button.CLICK);
        resolve(100, List.of(raise(shield), hit), List.of(crit));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "T 时刻新举盾被拒");
        assertEquals(Button.CLICK, arb.get(Channel.MOUSE_L));
        assertEquals(2, shield.denied.size());

        crit.plan = IntentOwner.NO_PLAN;
        resolve(101, List.of(raise(shield)), List.of(crit));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "T+1 计划已撤仍不新举（出手回报 T+2 才到，4q）");
        resolve(102, List.of(raise(shield)), List.of(crit));
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
    }

    @Test
    void shieldHeldAtLeastBlockDelay() {
        // AC-Q4-2（0.7.9）：举盾（minHold）后 5 tick 内低于 ESCAPE 的单独松右键不生效、没人申请也继续按住；ESCAPE 与出手计划的合成松盾照常
        TestOwner main = new TestOwner(Band.MAIN, 0), shield = new TestOwner(Band.PARALLEL, 1), esc = new TestOwner(Band.ESCAPE, 2);
        Intent up = raise(shield);
        up.minHold = true;
        resolve(10, List.of(up), List.of());
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
        resolve(11, List.of(Intent.of(main).put(Channel.MOUSE_R, Button.RELEASE)), List.of());
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R), "MAIN 松右键在举起后 1 tick 不生效");
        // 11-13 起按满 SHIELD_HOLD（10 = 举满 blockDelay 的 5 + 至少挡 5）
        for (long t = 12; t <= 19; t++) {
            resolve(t, List.of(), List.of());
            assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R), "tick " + t + " 没人申请也按满 10 tick");
        }
        resolve(20, List.of(Intent.of(main).put(Channel.MOUSE_R, Button.RELEASE)), List.of());
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "满 10 tick 后照松");

        Arbiter a = new Arbiter();
        Intent up2 = raise(shield);
        up2.minHold = true;
        a.resolve(10, List.of(up2), List.of());
        a.resolve(11, List.of(Intent.of(esc).put(Channel.MOUSE_R, Button.RELEASE)), List.of());
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_R), "ESCAPE 松盾照常");
    }

    @Test
    void clearHoldContinuesWhileCrosshairStaysOnTheWeb() {
        // 作者 11-19 剪网：按住剪网的技能下一 tick 等冷却不再申请左键（或已收尾），准星还在那张网上就以它的名义续按；准星离开网、别人要左键时不续
        TestOwner melee = new TestOwner(Band.MAIN, 1), other = new TestOwner(Band.MAIN, 2);
        Arbiter a = new Arbiter();
        a.clearing(true);
        a.resolve(10, List.of(Intent.of(melee).put(Channel.MOUSE_L, Button.HOLD)), List.of(melee));
        a.resolve(11, List.of(), List.of(melee));
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_L));
        assertTrue(a.granted().stream().anyMatch(it -> it.get(Channel.MOUSE_L) == Button.HOLD && it.owner() == melee), "补的 HOLD 在授予列表里");
        a.resolve(12, List.of(Intent.of(other).put(Channel.MOUSE_L, Button.CLICK)), List.of(melee, other));
        assertEquals(Button.CLICK, a.get(Channel.MOUSE_L), "别人要左键时照仲裁");
        a.resolve(13, List.of(), List.of(melee));
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_L), "上一 tick 不是剪网的按住，不续");
        a.resolve(14, List.of(Intent.of(melee).put(Channel.MOUSE_L, Button.HOLD)), List.of(melee));
        a.resolve(15, List.of(), List.of());
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_L), "出手技能已收尾也续按");
        a.resolve(16, List.of(Intent.of(melee).put(Channel.MOUSE_L, Button.HOLD)), List.of(melee));
        a.clearing(false);
        a.resolve(17, List.of(), List.of(melee));
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_L), "准星离开网，不续");
    }

    @Test
    void keptShieldIsGrantedAndServerDropCounts() {
        // AC-Q4-2（0.8.3）：①"没人申请也按住"要进授予列表（输入层只照授予的捆写键）；②按住满 2 tick 后快照说服务端不在用了，按上一 tick 放下算，noTap 举盾等满 MIN_DOWN
        TestOwner shield = new TestOwner(Band.PARALLEL, 1);
        Arbiter a = new Arbiter();
        Intent up = raise(shield);
        up.minHold = up.noTap = true;
        a.resolve(10, List.of(up), List.of(), false);
        a.resolve(11, List.of(), List.of(), true);
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_R));
        assertTrue(a.granted().stream().anyMatch(it -> it.get(Channel.MOUSE_R) == Button.HOLD && it.owner() == shield), "补的 HOLD 在授予列表里");
        for (long t = 12; t <= 14; t++) {
            Intent u = raise(shield);
            u.minHold = u.noTap = true;
            a.resolve(t, List.of(u), List.of(), true);
        }
        Intent u15 = raise(shield);
        u15.minHold = u15.noTap = true;
        a.resolve(15, List.of(u15), List.of(), false);
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_R), "服务端 14 放下了：15 不立刻重举");
        Intent u16 = raise(shield);
        u16.noTap = true;
        a.resolve(16, List.of(u16), List.of(), false);
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_R));
        Intent u17 = raise(shield);
        u17.noTap = true;
        a.resolve(17, List.of(u17), List.of(), false);
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_R), "放下满 3 tick");
    }

    @Test
    void noTapRaiseWaitsMinDown() {
        // AC-Q4-2（0.8.3）：①出手计划 T−1 合成松盾、T 那一 tick 计划撤了：noTap 举盾在 T、T+1 不新举，T+2 才举（服务端放下 3 tick）；
        // ②显式松盾后下一 tick 升 REFLEX 的 noTap 举盾也等满 MIN_DOWN；不标 noTap 的照旧
        TestOwner main = new TestOwner(Band.MAIN, 0), shield = new TestOwner(Band.PARALLEL, 1), reflex = new TestOwner(Band.REFLEX, 2);
        Intent up = raise(shield);
        up.minHold = up.noTap = true;
        // 11-13 举盾按满 SHIELD_HOLD（10）：举起满 10 tick 之后 T−1 的合成松盾才生效，所以从 tick 5 举起
        resolve(5, List.of(up), List.of());
        for (long t = 6; t <= 18; t++) {
            Intent u = raise(shield);
            u.minHold = u.noTap = true;
            resolve(t, List.of(u), List.of());
        }
        main.plan = 20;
        Intent u19 = raise(shield);
        u19.noTap = true;
        resolve(19, List.of(u19), List.of(main));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "T−1 合成松盾");
        main.plan = IntentOwner.NO_PLAN;
        for (long t = 20; t <= 21; t++) {
            Intent u = raise(shield);
            u.noTap = true;
            resolve(t, List.of(u), List.of(main));
            assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "tick " + t + " 计划撤了也不在放下 2 tick 内重举");
        }
        Intent u22 = raise(shield);
        u22.noTap = true;
        resolve(22, List.of(u22), List.of(main));
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R), "放下满 3 tick 照举");

        Arbiter a = new Arbiter();
        Intent r0 = raise(reflex);
        r0.noTap = true;
        a.resolve(10, List.of(r0), List.of());
        a.resolve(11, List.of(Intent.of(main).put(Channel.MOUSE_R, Button.RELEASE)), List.of());
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_R));
        Intent r1 = raise(reflex);
        r1.noTap = true;
        a.resolve(12, List.of(r1), List.of());
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_R), "REFLEX 的 noTap 举盾放下 1 tick 不重举");
        a.resolve(13, List.of(raise(reflex)), List.of());
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_R), "不标 noTap 的 REFLEX 照举");
    }

    @Test
    void explicitReleaseBlocksLowerRaiseForShieldDelay() {
        // 4q：高优先级显式松右键后 5 tick 内低优先级不新举盾；同一技能与更高优先级照举
        TestOwner tail = new TestOwner(Band.MAIN, 0), shield = new TestOwner(Band.PARALLEL, 1), reflex = new TestOwner(Band.REFLEX, 2);
        resolve(10, List.of(raise(shield)), List.of());
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
        resolve(11, List.of(Intent.of(tail).put(Channel.MOUSE_R, Button.RELEASE), raise(shield)), List.of());
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R));
        for (long t = 12; t <= 16; t++) {
            resolve(t, List.of(raise(shield)), List.of());
            assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R), "tick " + t + " 松手后 5 tick 内不重举");
        }
        resolve(17, List.of(raise(shield)), List.of());
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));

        Arbiter a = new Arbiter();
        a.resolve(11, List.of(Intent.of(tail).put(Channel.MOUSE_R, Button.RELEASE)), List.of());
        a.resolve(12, List.of(raise(reflex)), List.of());
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_R), "REFLEX 自保不受限");
        Arbiter b = new Arbiter();
        b.resolve(11, List.of(Intent.of(tail).put(Channel.MOUSE_R, Button.RELEASE)), List.of());
        b.resolve(12, List.of(Intent.of(tail).put(Channel.MOUSE_R, Button.HOLD)), List.of());
        assertEquals(Button.HOLD, b.get(Channel.MOUSE_R), "松手的技能自己可以再按");
    }

    @Test
    void releasingAnEmptyHandBlocksNobody() {
        TestOwner aim = new TestOwner(Band.ESCAPE, 0), eat = new TestOwner(Band.MAIN, 1);
        for (long t = 10; t < 14; t++) resolve(t, List.of(Intent.of(aim).put(Channel.MOUSE_R, Button.RELEASE)), List.of());
        resolve(14, List.of(raise(eat)), List.of());
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
    }

    @Test
    void newRaiseRejectedFromTMinus5() {
        TestOwner crit = new TestOwner(Band.MAIN, 0), shield = new TestOwner(Band.PARALLEL, 1);
        crit.plan = 100;
        resolve(94, List.of(), List.of(crit));
        resolve(95, List.of(raise(shield)), List.of(crit));
        assertEquals(Button.RELEASE, arb.get(Channel.MOUSE_R));
        assertEquals(1, shield.denied.size());

        Arbiter early = new Arbiter();
        // 11-13 起不新举的窗口是 SHIELD_ROOM（15）：T−15 起拒，T−16 还能举
        early.resolve(85, List.of(raise(shield)), List.of(crit));
        assertEquals(Button.RELEASE, early.get(Channel.MOUSE_R), "T−15 起不新举");
        Arbiter earlier = new Arbiter();
        earlier.resolve(84, List.of(raise(shield)), List.of(crit));
        assertEquals(Button.HOLD, earlier.get(Channel.MOUSE_R), "T−16 还能举盾");
    }

    @Test
    void higherBandRaiseIsNotBlocked() {
        // 自保举盾（REFLEX）不受 MAIN 攻击计划约束，并压过补出的松右键
        TestOwner crit = new TestOwner(Band.MAIN, 0), reflexShield = new TestOwner(Band.REFLEX, 1);
        crit.plan = 100;
        resolve(97, List.of(), List.of(crit));
        resolve(98, List.of(raise(reflexShield)), List.of(crit));
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
        resolve(99, List.of(raise(reflexShield)), List.of(crit));
        assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
        assertTrue(reflexShield.denied.isEmpty());
        assertTrue(crit.denied.isEmpty());
    }

    @Test
    void plannerOwnRightClaimSuppressesSyntheticRelease() {
        TestOwner crit = new TestOwner(Band.MAIN, 0);
        crit.plan = 100;
        Intent own = Intent.of(crit).put(Channel.MOUSE_R, Button.CLICK);
        resolve(99, List.of(own), List.of(crit));
        assertEquals(Button.CLICK, arb.get(Channel.MOUSE_R));
        assertEquals(List.of(own), arb.granted());
    }

    @Test
    void noPlanNoInterference() {
        TestOwner idle = new TestOwner(Band.MAIN, 0), shield = new TestOwner(Band.PARALLEL, 1);
        for (long t = 0; t < 10; t++) {
            resolve(t, List.of(raise(shield)), List.of(idle));
            assertEquals(Button.HOLD, arb.get(Channel.MOUSE_R));
        }
        assertTrue(shield.denied.isEmpty());
    }

    /** 主手钉住（stance_v3 §4，作者 11-07「打起来也照设定」）：别的技能换到不许的格只摘掉换格、其余照交；许的格（合主手类别 / 空手时别的空格）照换；姿态车道不受限 */
    @Test
    void pinnedMainHandStripsOtherSkillsHotbarSwitchesButKeepsTheRest() {
        arb.hotbar(0, v -> v instanceof HotbarSlot h ? h.slot() : -1);
        arb.pin(true, 1 << 4);
        TestOwner melee = new TestOwner(Band.MAIN, 0);
        Intent hit = Intent.of(melee).put(Channel.HOTBAR, new HotbarSlot(2)).put(Channel.MOUSE_L, Button.CLICK);
        resolve(0, List.of(hit), List.of());
        assertNull(arb.get(Channel.HOTBAR), "the sword slot is not allowed: no switch");
        assertEquals(Button.CLICK, arb.get(Channel.MOUSE_L), "the attack still goes out with what is in hand (fists / the bow)");
        assertTrue(melee.denied.isEmpty());
        assertEquals(1, arb.pinStripped);
        TestOwner same = new TestOwner(Band.MAIN, 1);
        resolve(1, List.of(Intent.of(same).put(Channel.HOTBAR, new HotbarSlot(4))), List.of());
        assertEquals(new HotbarSlot(4), arb.get(Channel.HOTBAR), "an allowed slot (same posture class) still switches");
        Arbiter fresh = new Arbiter();
        fresh.hotbar(0, v -> v instanceof HotbarSlot h ? h.slot() : -1);
        fresh.pin(true, 0);
        TestOwner posture = new TestOwner(Band.COMMAND, 3);
        Intent own = Intent.of(posture).put(Channel.HOTBAR, new HotbarSlot(6));
        own.posture = true;
        fresh.resolve(0, List.of(own), List.of());
        assertEquals(new HotbarSlot(6), fresh.get(Channel.HOTBAR), "the posture lane itself is exempt");
        fresh.pin(false, 0);
        fresh.resolve(1, List.of(Intent.of(melee).put(Channel.HOTBAR, new HotbarSlot(2))), List.of());
        assertEquals(new HotbarSlot(2), fresh.get(Channel.HOTBAR), "main hand 照常：nothing is pinned");
    }

    /**
     * 作者 11-08「不能，仪态锁死手上」：仪态设了主手时吃喝（金苹果）、图腾、REFLEX / ESCAPE（珍珠）都换不走主手，连带的右键也摘掉；仪态设了副手时谁的 F 都不按；
     * 只有「照常」放开
     */
    @Test
    void postureLocksTheHandsAgainstEatingTotemsAndEscapes() {
        arb.hotbar(1, v -> v instanceof HotbarSlot h ? h.slot() : v instanceof String s && s.equals("F") ? Arbiter.HOTBAR_F : -1);
        arb.pin(true, 1 << 6);
        TestOwner eat = new TestOwner(Band.MAIN, 0);
        resolve(0, List.of(Intent.of(eat).put(Channel.HOTBAR, new HotbarSlot(2)).put(Channel.MOUSE_R, Button.HOLD)), List.of());
        assertNull(arb.get(Channel.HOTBAR), "no switch to the golden apple");
        assertNotEquals(Button.HOLD, arb.get(Channel.MOUSE_R), "and no eating with whatever is in hand");
        TestOwner totem = new TestOwner(Band.REFLEX, 1);
        resolve(1, List.of(Intent.of(totem).put(Channel.HOTBAR, new HotbarSlot(7))), List.of());
        assertNull(arb.get(Channel.HOTBAR), "REFLEX does not select the totem either");
        resolve(2, List.of(Intent.of(totem).put(Channel.HOTBAR, "F")), List.of());
        assertNull(arb.get(Channel.HOTBAR), "F would put the offhand item into the pinned hand");
        TestOwner pearl = new TestOwner(Band.ESCAPE, 2);
        resolve(3, List.of(Intent.of(pearl).put(Channel.HOTBAR, new HotbarSlot(5)).put(Channel.MOUSE_R, Button.CLICK)), List.of());
        assertNull(arb.get(Channel.HOTBAR), "ESCAPE does not switch to the pearl");
        assertNotEquals(Button.CLICK, arb.get(Channel.MOUSE_R), "nor throws what is in hand");
        resolve(4, List.of(Intent.of(pearl).put(Channel.HOTBAR, new HotbarSlot(6))), List.of());
        assertEquals(new HotbarSlot(6), arb.get(Channel.HOTBAR), "another empty slot keeps the hand empty: allowed");
        // 只有副手设了：主手的换格照常，F 摘掉
        arb.pin(false, 0, true);
        resolve(5, List.of(Intent.of(totem).put(Channel.HOTBAR, "F")), List.of());
        assertNull(arb.get(Channel.HOTBAR), "off hand under posture: no F");
        resolve(6, List.of(Intent.of(eat).put(Channel.HOTBAR, new HotbarSlot(2)).put(Channel.MOUSE_R, Button.HOLD)), List.of());
        assertEquals(new HotbarSlot(2), arb.get(Channel.HOTBAR), "main hand 照常：eating switches as before");
        Arbiter free = new Arbiter();
        free.hotbar(1, v -> v instanceof String s && s.equals("F") ? Arbiter.HOTBAR_F : -1);
        free.pin(false, 0, false);
        free.resolve(0, List.of(Intent.of(totem).put(Channel.HOTBAR, "F")), List.of());
        assertEquals("F", free.get(Channel.HOTBAR), "both 照常：F goes out");
    }

    /** 仪态「照常」（默认快照）不锁手：吃金苹果的换格 + 右键、REFLEX 换图腾格、F 都照交（0.9.1 melee t2 排查，bc3c8ec9 的锁只在仪态设了手时生效） */
    @Test
    void defaultPostureLeavesEatingTotemAndReflexSwitchesAlone() {
        Snapshot s = new Snapshot();
        assertFalse(s.mainHeld(), "照常：main hand not held by posture");
        assertFalse(s.offHeld(), "照常：off hand not held by posture");
        Arbiter a = new Arbiter();
        a.hotbar(1, v -> v instanceof HotbarSlot h ? h.slot() : v instanceof String t && t.equals("F") ? Arbiter.HOTBAR_F : -1);
        a.pin(s.mainHeld(), s.ceremony.pinMask, s.offHeld());
        TestOwner eat = new TestOwner(Band.MAIN, 0), totem = new TestOwner(Band.REFLEX, 1);
        a.resolve(0, List.of(Intent.of(eat).put(Channel.HOTBAR, new HotbarSlot(2)).put(Channel.MOUSE_R, Button.HOLD)), List.of());
        assertEquals(new HotbarSlot(2), a.get(Channel.HOTBAR), "switch to the golden apple");
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_R), "and eat it");
        a.resolve(1, List.of(Intent.of(totem).put(Channel.HOTBAR, new HotbarSlot(7))), List.of());
        assertEquals(new HotbarSlot(7), a.get(Channel.HOTBAR), "REFLEX selects the totem slot");
        a.resolve(2, List.of(Intent.of(totem).put(Channel.HOTBAR, "F")), List.of());
        assertEquals("F", a.get(Channel.HOTBAR), "F to the offhand");
    }

    /** 刚举起的副手盾被 REFLEX 按 F 换成图腾：取消 young 盾续按，不再同 tick 合成 MOUSE_R HOLD 误用换进主手的物品 */
    @Test
    void offhandSwapCancelsYoungShieldKeep() {
        Arbiter a = new Arbiter();
        a.hotbar(0, v -> v instanceof HotbarSlot h ? h.slot() : "F".equals(v) ? Arbiter.HOTBAR_F : -1);
        TestOwner shield = new TestOwner(Band.PARALLEL, 5);
        TestOwner totem = new TestOwner(Band.REFLEX, 1);

        Intent raise = Intent.of(shield).put(Channel.MOUSE_R, Button.HOLD);
        raise.minHold = true;
        a.resolve(1, List.of(raise), List.of(), false);
        assertEquals(Button.HOLD, a.get(Channel.MOUSE_R));

        // 下一 tick TotemSwap 按 F 把盾换出副手，没人申请 MOUSE_R：不应再合成 HOLD
        a.resolve(2, List.of(Intent.of(totem).put(Channel.HOTBAR, "F")), List.of(), true);
        assertEquals("F", a.get(Channel.HOTBAR));
        assertEquals(Button.RELEASE, a.get(Channel.MOUSE_R), "F 换副手后取消 young 盾续按");
    }

    @Test
    void carriedBundleBeatsCommandLookAndSneak() {
        TestOwner glide = new TestOwner(Band.MAIN, 0), idle = new TestOwner(Band.COMMAND, 6, 1);
        Intent dive = Intent.of(glide).put(Channel.LOOK, "glide").put(Channel.MOVE_PLANAR, Move.NONE).put(Channel.JUMP, true).put(Channel.SNEAK, false);
        Intent look = Intent.of(idle).put(Channel.LOOK, "idle");
        Intent crouch = Intent.of(idle).put(Channel.SNEAK, true);
        Arbiter.carry(dive, true);
        resolve(0, List.of(look, crouch, dive), List.of());
        assertEquals("glide", arb.get(Channel.LOOK));
        assertEquals(Boolean.TRUE, arb.get(Channel.JUMP));
        assertEquals(Boolean.FALSE, arb.get(Channel.SNEAK));
        assertEquals(List.of(dive), arb.granted());
        assertTrue(glide.denied.isEmpty());
    }

    @Test
    void uncarriedMainBundleStillLosesToCommand() {
        TestOwner glide = new TestOwner(Band.MAIN, 0), idle = new TestOwner(Band.COMMAND, 1);
        Intent dive = Intent.of(glide).put(Channel.LOOK, "glide").put(Channel.JUMP, true).put(Channel.SNEAK, false);
        Intent crouch = Intent.of(idle).put(Channel.SNEAK, true);
        resolve(0, List.of(crouch, dive), List.of());
        assertEquals(Boolean.FALSE, arb.get(Channel.JUMP));
        assertNull(arb.get(Channel.LOOK));
        assertEquals(List.of(dive), glide.denied);
    }

    @Test
    void escapeAndReflexStillBeatCarriedBundle() {
        for (Band b : new Band[]{Band.ESCAPE, Band.STRIKE, Band.REFLEX}) {
            TestOwner glide = new TestOwner(Band.MAIN, 0), guard = new TestOwner(b, 1);
            Intent dive = Intent.of(glide).put(Channel.LOOK, "glide").put(Channel.JUMP, true);
            Intent save = Intent.of(guard).put(Channel.LOOK, "save");
            Arbiter.carry(dive, true);
            resolve(0, List.of(dive, save), List.of());
            assertEquals("save", arb.get(Channel.LOOK), b.name());
            assertEquals(List.of(dive), glide.denied, b.name());
        }
    }

    @Test
    void carryKeepsExplicitBandsAndOrderAmongCarriers() {
        TestOwner lift = new TestOwner(Band.COMMAND, 0), slot = new TestOwner(Band.MAIN, 1), idle = new TestOwner(Band.COMMAND, 6, 2);
        Intent yield = Intent.of(lift).band(Band.MAIN).subPriority(-1).put(Channel.LOOK, "yield");
        Intent take = Intent.of(slot).put(Channel.LOOK, "slot");
        Intent glance = Intent.of(idle).put(Channel.LOOK, "idle");
        Arbiter.carry(yield, true);
        Arbiter.carry(take, true);
        resolve(0, List.of(yield, glance, take), List.of());
        assertEquals("slot", arb.get(Channel.LOOK), "a handoff fallback that lowered its own band stays below");
        Intent fly = Intent.of(lift).put(Channel.LOOK, "lift");
        Intent take2 = Intent.of(slot).put(Channel.LOOK, "slot");
        Arbiter.carry(fly, true);
        Arbiter.carry(take2, true);
        resolve(1, List.of(take2, fly), List.of());
        assertEquals("lift", arb.get(Channel.LOOK), "between carriers the mounted bands still order");
        Intent reflex = Intent.of(slot).band(Band.REFLEX).put(Channel.SNEAK, false);
        Arbiter.carry(reflex, true);
        assertEquals(Band.REFLEX, reflex.band());
        assertFalse(reflex.carried);
    }

    @Test
    void carryKeepsTheMountedHotbarRank() {
        TestOwner glide = new TestOwner(Band.MAIN, 0), buff = new TestOwner(Band.COMMAND, 1);
        arb.hotbar(0, v -> v instanceof HotbarSlot h ? h.slot() : -1);
        resolve(0, List.of(Intent.of(buff).put(Channel.HOTBAR, new HotbarSlot(3))), List.of());
        arb.hotbar(3, v -> v instanceof HotbarSlot h ? h.slot() : -1);
        Intent mace = Intent.of(glide).put(Channel.HOTBAR, new HotbarSlot(5));
        Arbiter.carry(mace, true);
        resolve(1, List.of(mace), List.of());
        assertEquals(List.of(mace), arb.granted(), "a carried MAIN bundle still outranks a COMMAND hotbar holder");
    }

    @Test
    void reusedBundleLeavesTheCarrierLaneWhenResetOff() {
        TestOwner glide = new TestOwner(Band.MAIN, 0), idle = new TestOwner(Band.COMMAND, 1);
        Intent dive = Intent.of(glide).put(Channel.LOOK, "glide");
        Intent look = Intent.of(idle).put(Channel.LOOK, "idle");
        Arbiter.carry(dive, true);
        resolve(0, List.of(look, dive), List.of());
        assertEquals("glide", arb.get(Channel.LOOK));
        Arbiter.carry(dive, false);
        resolve(1, List.of(look, dive), List.of());
        assertEquals("idle", arb.get(Channel.LOOK));
    }

    /**
     * 磁带 force_t3 t4417–4425 重放：珍珠逃生（ESCAPE）选了珍珠格成了快捷栏持有者，残血换图腾（REFLEX）的选格被同档持有挡了 3 tick。
     * 反射高过逃生：第一次申请就选中图腾格，选格 → F 两步里珍珠捆换不走快捷栏，F 之后珍珠捆照常拿回
     */
    @Test
    void reflexTotemSwapIsNotHeldOffByAnEscapeHotbarHolder() {
        TestOwner totem = new TestOwner(Band.REFLEX, 0), pearl = new TestOwner(Band.ESCAPE, 1);
        Arbiter.HotbarTarget slots = v -> v instanceof HotbarSlot h ? h.slot() : "F".equals(v) ? Arbiter.HOTBAR_F : -1;
        java.util.function.Supplier<Intent> pearlHand = () -> Intent.of(pearl).put(Channel.HOTBAR, new HotbarSlot(5)).put(Channel.MOUSE_R, Button.RELEASE);
        arb.hotbar(0, slots);
        resolve(4417, List.of(pearlHand.get()), List.of());
        arb.hotbar(5, slots);
        for (long t = 4418; t < 4420; t++) resolve(t, List.of(pearlHand.get()), List.of());
        Intent select = urgent(Intent.of(totem).put(Channel.HOTBAR, new HotbarSlot(3)));
        Intent held = pearlHand.get();
        resolve(4420, List.of(held, select), List.of());
        assertTrue(arb.granted().contains(select), "the totem slot is selected on the first request");
        arb.hotbar(3, slots);
        Intent back = Intent.of(pearl).put(Channel.HOTBAR, new HotbarSlot(5)).put(Channel.MOUSE_R, Button.RELEASE);
        Intent f = urgent(Intent.of(totem).put(Channel.HOTBAR, "F"));
        resolve(4421, List.of(back, f), List.of());
        assertEquals("F", arb.get(Channel.HOTBAR), "F follows the selection");
        assertTrue(pearl.denied.contains(back), "the pearl bundle cannot pull the hand away between the two steps");
        Intent after = pearlHand.get();
        resolve(4422, List.of(after), List.of());
        assertEquals(List.of(after), arb.granted(), "after F the pearl bundle gets the hotbar back");
    }

    /**
     * 图腾放哪只手只有一个答案：副手。防锤的主手图腾层（REFLEX sub −1）先选中图腾格成了持有者，TotemSwap 的 F 下一 tick 就要按得出去；
     * 按晚了 TotemSwap 过了换装时限进冷却，主手图腾层拿满 60 tick 谁都不出手
     */
    @Test
    void offhandTotemFIsNotHeldOffByTheMainHandTotemLayer() {
        TestOwner swap = new TestOwner(Band.REFLEX, 0, 0), mainTotem = new TestOwner(Band.REFLEX, -1, 1);
        Arbiter.HotbarTarget slots = v -> v instanceof HotbarSlot h ? h.slot() : "F".equals(v) ? Arbiter.HOTBAR_F : -1;
        arb.hotbar(0, slots);
        resolve(0, List.of(urgent(Intent.of(mainTotem).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(3)))), List.of());
        arb.hotbar(3, slots);
        Intent hold = urgent(Intent.of(mainTotem).subPriority(-1).put(Channel.HOTBAR, new HotbarSlot(3)));
        Intent f = urgent(Intent.of(swap).put(Channel.HOTBAR, "F"));
        resolve(1, List.of(hold, f), List.of());
        assertEquals("F", arb.get(Channel.HOTBAR), "the totem goes to the off hand on the next tick");
        assertTrue(swap.denied.isEmpty());
    }

    /** 只有保命换手越过持有：出手（STRIKE）选了锤、下一 tick 点击，普通 REFLEX 换格（补盾、恢复原格）照旧等它；图腾换手不等 */
    @Test
    void onlyUrgentHandSwapsSkipAStrikeHold() {
        TestOwner strike = new TestOwner(Band.STRIKE, 0), shield = new TestOwner(Band.REFLEX, 1), totem = new TestOwner(Band.REFLEX, 2);
        Arbiter.HotbarTarget slots = v -> v instanceof HotbarSlot h ? h.slot() : "F".equals(v) ? Arbiter.HOTBAR_F : -1;
        arb.hotbar(0, slots);
        resolve(0, List.of(Intent.of(strike).put(Channel.HOTBAR, new HotbarSlot(5))), List.of());
        arb.hotbar(5, slots);
        Intent hit = Intent.of(strike).put(Channel.HOTBAR, new HotbarSlot(5)).put(Channel.MOUSE_L, Button.CLICK);
        Intent restore = Intent.of(shield).put(Channel.HOTBAR, new HotbarSlot(1));
        resolve(1, List.of(hit, restore), List.of());
        assertEquals(List.of(hit), arb.granted(), "an ordinary reflex swap waits for the strike");
        assertEquals("hotbar", restore.denyReason);
        Intent hit2 = Intent.of(strike).put(Channel.HOTBAR, new HotbarSlot(5)).put(Channel.MOUSE_L, Button.CLICK);
        Intent save = urgent(Intent.of(totem).put(Channel.HOTBAR, new HotbarSlot(3)));
        resolve(2, List.of(hit2, save), List.of());
        assertEquals(new HotbarSlot(3), arb.get(Channel.HOTBAR), "the totem does not wait");
    }

    /** 两个反射不逐 tick 翻格：图腾选格持有后，隔 tick 出现的普通 REFLEX 换格在持有期内拿不走快捷栏 */
    @Test
    void urgentTotemAndAnIntermittentReflexDoNotFlicker() {
        TestOwner shield = new TestOwner(Band.REFLEX, 1, 0), totem = new TestOwner(Band.REFLEX, 0, 1);
        int[] selected = {0};
        Arbiter.HotbarTarget slots = v -> v instanceof HotbarSlot h ? h.slot() : -1;
        StringBuilder seen = new StringBuilder();
        for (long t = 0; t < 6; t++) {
            arb.hotbar(selected[0], slots);
            List<Intent> in = t % 2 == 0
                    ? List.of(Intent.of(shield).put(Channel.HOTBAR, new HotbarSlot(4)), urgent(Intent.of(totem).put(Channel.HOTBAR, new HotbarSlot(3))))
                    : List.of(urgent(Intent.of(totem).put(Channel.HOTBAR, new HotbarSlot(3))));
            resolve(t, in, List.of());
            if (arb.get(Channel.HOTBAR) instanceof HotbarSlot h) selected[0] = h.slot();
            seen.append(selected[0]);
        }
        assertEquals("433333", seen.toString());
    }

    private static Intent urgent(Intent it) {
        it.urgentHand = true;
        return it;
    }
}
